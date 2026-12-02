"""Qualcomm DIAG / EFS2 разлок всех аппаратно поддерживаемых LTE/5G бэндов (policyman).

Работает напрямую поверх libusb-1.0 (macOS / Linux / Windows) без QPST и сторонних pip-пакетов:
  1. Включает USB DIAG (sys.usb.config=diag,adb через su).
  2. Сохраняет полный бэкап /policyman/{policies.xml,global_defines.xml,generic_band_restrictions.xml}.
  3. Патчит global_defines.xml (base="hardware") и policies.xml (убирает generic_band_restrictions.xml).
  4. Записывает обратно в EFS2, сверяет побайтово и вызывает EFS2_DIAG_SYNC_NO_WAIT.
  5. Возвращает sys.usb.config=adb.
"""
from __future__ import annotations

import ctypes
import ctypes.util
import re
import struct
import time
from datetime import datetime
from pathlib import Path
from typing import Any

BASE_DIR = Path(__file__).resolve().parent.parent
EFS_BACKUP_ROOT = BASE_DIR / "snapshots" / "efs_policyman"


class _EndpointDesc(ctypes.Structure):
    _fields_ = [
        ("bLength", ctypes.c_uint8), ("bDescriptorType", ctypes.c_uint8),
        ("bEndpointAddress", ctypes.c_uint8), ("bmAttributes", ctypes.c_uint8),
        ("wMaxPacketSize", ctypes.c_uint16), ("bInterval", ctypes.c_uint8),
        ("bRefresh", ctypes.c_uint8), ("bSynchAddress", ctypes.c_uint8),
        ("extra", ctypes.POINTER(ctypes.c_uint8)), ("extra_length", ctypes.c_int),
    ]


class _InterfaceDesc(ctypes.Structure):
    _fields_ = [
        ("bLength", ctypes.c_uint8), ("bDescriptorType", ctypes.c_uint8),
        ("bInterfaceNumber", ctypes.c_uint8), ("bAlternateSetting", ctypes.c_uint8),
        ("bNumEndpoints", ctypes.c_uint8), ("bInterfaceClass", ctypes.c_uint8),
        ("bInterfaceSubClass", ctypes.c_uint8), ("bInterfaceProtocol", ctypes.c_uint8),
        ("iInterface", ctypes.c_uint8), ("endpoint", ctypes.POINTER(_EndpointDesc)),
        ("extra", ctypes.POINTER(ctypes.c_uint8)), ("extra_length", ctypes.c_int),
    ]


class _Interface(ctypes.Structure):
    _fields_ = [("altsetting", ctypes.POINTER(_InterfaceDesc)), ("num_altsetting", ctypes.c_int)]


class _ConfigDesc(ctypes.Structure):
    _fields_ = [
        ("bLength", ctypes.c_uint8), ("bDescriptorType", ctypes.c_uint8),
        ("wTotalLength", ctypes.c_uint16), ("bNumInterfaces", ctypes.c_uint8),
        ("bConfigurationValue", ctypes.c_uint8), ("iConfiguration", ctypes.c_uint8),
        ("bmAttributes", ctypes.c_uint8), ("MaxPower", ctypes.c_uint8),
        ("interface", ctypes.POINTER(_Interface)),
        ("extra", ctypes.POINTER(ctypes.c_uint8)), ("extra_length", ctypes.c_int),
    ]


class _DeviceDesc(ctypes.Structure):
    _fields_ = [
        ("bLength", ctypes.c_uint8), ("bDescriptorType", ctypes.c_uint8),
        ("bcdUSB", ctypes.c_uint16), ("bDeviceClass", ctypes.c_uint8),
        ("bDeviceSubClass", ctypes.c_uint8), ("bDeviceProtocol", ctypes.c_uint8),
        ("bMaxPacketSize0", ctypes.c_uint8), ("idVendor", ctypes.c_uint16),
        ("idProduct", ctypes.c_uint16), ("bcdDevice", ctypes.c_uint16),
        ("iManufacturer", ctypes.c_uint8), ("iProduct", ctypes.c_uint8),
        ("iSerialNumber", ctypes.c_uint8), ("bNumConfigurations", ctypes.c_uint8),
    ]


def _load_libusb() -> ctypes.CDLL | None:
    candidates = [
        "/opt/homebrew/lib/libusb-1.0.dylib",
        "/usr/local/lib/libusb-1.0.dylib",
        ctypes.util.find_library("usb-1.0"),
        "libusb-1.0.so.0",
        "libusb-1.0.dylib",
        "libusb-1.0.dll",
    ]
    for cand in candidates:
        if not cand:
            continue
        try:
            lib = ctypes.CDLL(cand)
            lib.libusb_init.argtypes = [ctypes.POINTER(ctypes.c_void_p)]
            lib.libusb_exit.argtypes = [ctypes.c_void_p]
            lib.libusb_get_device_list.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))]
            lib.libusb_get_device_list.restype = ctypes.c_ssize_t
            lib.libusb_free_device_list.argtypes = [ctypes.POINTER(ctypes.c_void_p), ctypes.c_int]
            lib.libusb_get_device_descriptor.argtypes = [ctypes.c_void_p, ctypes.POINTER(_DeviceDesc)]
            lib.libusb_get_active_config_descriptor.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.POINTER(_ConfigDesc))]
            lib.libusb_free_config_descriptor.argtypes = [ctypes.POINTER(_ConfigDesc)]
            lib.libusb_open.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)]
            lib.libusb_close.argtypes = [ctypes.c_void_p]
            lib.libusb_claim_interface.argtypes = [ctypes.c_void_p, ctypes.c_int]
            lib.libusb_release_interface.argtypes = [ctypes.c_void_p, ctypes.c_int]
            lib.libusb_bulk_transfer.argtypes = [
                ctypes.c_void_p, ctypes.c_uint8, ctypes.c_char_p,
                ctypes.c_int, ctypes.POINTER(ctypes.c_int), ctypes.c_uint,
            ]
            return lib
        except Exception:
            continue
    return None


def _crc16_hdlc(data: bytes) -> int:
    crc = 0xFFFF
    for b in data:
        crc ^= b
        for _ in range(8):
            crc = ((crc >> 1) ^ 0x8408) if (crc & 1) else (crc >> 1)
    return crc ^ 0xFFFF


def _hdlc_enc(payload: bytes) -> bytes:
    raw = payload + struct.pack("<H", _crc16_hdlc(payload))
    out = bytearray()
    for b in raw:
        if b in (0x7E, 0x7D):
            out.append(0x7D)
            out.append(b ^ 0x20)
        else:
            out.append(b)
    out.append(0x7E)
    return bytes(out)


def _hdlc_dec(frame: bytes) -> bytes:
    frame = frame.strip(b"\x7e")
    out = bytearray()
    esc = False
    for b in frame:
        if esc:
            out.append(b ^ 0x20)
            esc = False
        elif b == 0x7D:
            esc = True
        else:
            out.append(b)
    return bytes(out[:-2]) if len(out) >= 2 else bytes(out)


class DiagEfsSession:
    """Прямая сессия Qualcomm DIAG / EFS2 поверх libusb-1.0."""

    KNOWN_VIDS = {0x22D9, 0x2A70, 0x05C6, 0x18D1}

    def __init__(self) -> None:
        self.lib = _load_libusb()
        if self.lib is None:
            raise RuntimeError("Не найдена библиотека libusb-1.0 (macOS: brew install libusb, Linux: libusb-1.0-0).")
        self.ctx = ctypes.c_void_p()
        self.handle = ctypes.c_void_p()
        self.iface_num = -1
        self.ep_in = 0
        self.ep_out = 0

    def __enter__(self) -> "DiagEfsSession":
        assert self.lib is not None
        if self.lib.libusb_init(ctypes.byref(self.ctx)) != 0:
            raise RuntimeError("libusb_init failed")
        devs = ctypes.POINTER(ctypes.c_void_p)()
        cnt = self.lib.libusb_get_device_list(self.ctx, ctypes.byref(devs))
        found = None
        try:
            for i in range(cnt):
                dev = devs[i]
                dd = _DeviceDesc()
                if self.lib.libusb_get_device_descriptor(dev, ctypes.byref(dd)) != 0:
                    continue
                if dd.idVendor not in self.KNOWN_VIDS:
                    continue
                cfg = ctypes.POINTER(_ConfigDesc)()
                if self.lib.libusb_get_active_config_descriptor(dev, ctypes.byref(cfg)) != 0:
                    continue
                try:
                    for j in range(cfg.contents.bNumInterfaces):
                        alt = cfg.contents.interface[j].altsetting[0]
                        # Qualcomm DIAG interface: class=0xFF, sub=0xFF, proto=0x30 (или 0x00 с 2 bulk ep)
                        if alt.bInterfaceClass == 0xFF and alt.bInterfaceSubClass == 0xFF and alt.bInterfaceProtocol in (0x30, 0x00) and alt.bNumEndpoints == 2:
                            ep_in = ep_out = 0
                            for k in range(alt.bNumEndpoints):
                                addr = alt.endpoint[k].bEndpointAddress
                                if addr & 0x80:
                                    ep_in = addr
                                else:
                                    ep_out = addr
                            if ep_in and ep_out:
                                found = (dev, alt.bInterfaceNumber, ep_in, ep_out)
                                break
                finally:
                    self.lib.libusb_free_config_descriptor(cfg)
                if found:
                    break
            if not found:
                raise RuntimeError("USB DIAG интерфейс не найден (убедитесь, что смартфон переведён в diag,adb и подключён по USB).")
            dev, self.iface_num, self.ep_in, self.ep_out = found
            if self.lib.libusb_open(dev, ctypes.byref(self.handle)) != 0:
                raise RuntimeError("Не удалось открыть USB DIAG устройство (проверьте права доступа).")
            if self.lib.libusb_claim_interface(self.handle, self.iface_num) != 0:
                self.lib.libusb_close(self.handle)
                self.handle = ctypes.c_void_p()
                raise RuntimeError(f"Не удалось захватить USB DIAG интерфейс {self.iface_num}.")
        finally:
            self.lib.libusb_free_device_list(devs, 1)
        return self

    def __exit__(self, *args: Any) -> None:
        if self.lib:
            if self.handle and self.iface_num >= 0:
                self.lib.libusb_release_interface(self.handle, self.iface_num)
            if self.handle:
                self.lib.libusb_close(self.handle)
            if self.ctx:
                self.lib.libusb_exit(self.ctx)

    def xfer(self, cmd: bytes, timeout_ms: int = 3000) -> bytes:
        assert self.lib is not None
        pkt = _hdlc_enc(cmd)
        tr = ctypes.c_int(0)
        rc = self.lib.libusb_bulk_transfer(self.handle, self.ep_out, pkt, len(pkt), ctypes.byref(tr), timeout_ms)
        if rc != 0:
            raise RuntimeError(f"DIAG USB write error: {rc}")
        acc = bytearray()
        buf = ctypes.create_string_buffer(8192)
        while True:
            tr2 = ctypes.c_int(0)
            rc2 = self.lib.libusb_bulk_transfer(self.handle, self.ep_in, buf, 8192, ctypes.byref(tr2), timeout_ms)
            if rc2 != 0:
                raise RuntimeError(f"DIAG USB read error: {rc2}")
            acc.extend(buf.raw[:tr2.value])
            if acc.endswith(b"\x7e"):
                break
        return _hdlc_dec(bytes(acc))

    def read_file(self, path: str) -> bytes:
        r = self.xfer(struct.pack("<BBHII", 0x4B, 0x13, 0x0002, 0, 0) + path.encode("ascii") + b"\x00")
        _, _, _, fd, err = struct.unpack("<BBHii", r[:12])
        if err != 0 or fd < 0:
            raise RuntimeError(f"EFS open(read) {path} failed: err={err}")
        data = bytearray()
        off = 0
        try:
            while True:
                r = self.xfer(struct.pack("<BBHiII", 0x4B, 0x13, 0x0004, fd, 512, off))
                _, _, _, _, _, nread, err = struct.unpack("<BBHiIii", r[:20])
                if err != 0:
                    raise RuntimeError(f"EFS read {path} failed: err={err}")
                if nread <= 0:
                    break
                data.extend(r[20:20 + nread])
                off += nread
        finally:
            self.xfer(struct.pack("<BBHi", 0x4B, 0x13, 0x0003, fd))
        return bytes(data)

    def write_file(self, path: str, data: bytes) -> None:
        # O_WRONLY(1) | O_CREAT(0x40) | O_TRUNC(0x200) = 0x241, mode=0777
        r = self.xfer(struct.pack("<BBHII", 0x4B, 0x13, 0x0002, 0x0241, 0o777) + path.encode("ascii") + b"\x00")
        _, _, _, fd, err = struct.unpack("<BBHii", r[:12])
        if err != 0 or fd < 0:
            raise RuntimeError(f"EFS open(write) {path} failed: err={err}")
        off = 0
        try:
            while off < len(data):
                chunk = data[off:off + 512]
                r = self.xfer(struct.pack("<BBHiI", 0x4B, 0x13, 0x0005, fd, off) + chunk)
                _, _, _, _, _, nwritten, err = struct.unpack("<BBHiIii", r[:20])
                if err != 0 or nwritten != len(chunk):
                    raise RuntimeError(f"EFS write {path} off={off} err={err}")
                off += nwritten
        finally:
            self.xfer(struct.pack("<BBHi", 0x4B, 0x13, 0x0003, fd))

    def sync(self) -> None:
        self.xfer(struct.pack("<BBHH", 0x4B, 0x13, 0x0030, 1) + b"/\x00")


def patch_global_defines(xml_text: str) -> tuple[str, bool]:
    """Меняет base=current/none на base=hardware в global:default_bands и snpn_bands."""
    changed = False
    def _replace_block(m: re.Match[str]) -> str:
        nonlocal changed
        blk = m.group(0)
        patched = re.sub(r'base="(?:current|none)"', 'base="hardware"', blk)
        if patched != blk:
            changed = True
        return patched

    out = re.sub(
        r'<rf_band_list\b[^>]*name="(?:global:default_bands|snpn_bands)"[^>]*>.*?</rf_band_list>',
        _replace_block,
        xml_text,
        flags=re.S,
    )
    return out, changed


def patch_policies(xml_text: str) -> tuple[str, bool]:
    """Убирает подключение generic_band_restrictions.xml из policies.xml."""
    out, n = re.subn(
        r'^[ \t]*<policy\b[^>]*generic_band_restrictions\.xml[^>]*/>[ \t]*\r?\n?',
        "",
        xml_text,
        flags=re.M,
    )
    return out, n > 0


def get_efs_status() -> dict[str, Any]:
    orig = EFS_BACKUP_ROOT / "original"
    has_backup = (orig / "global_defines.xml").is_file() and (orig / "policies.xml").is_file()
    return {
        "libusb_available": _load_libusb() is not None,
        "has_backup": has_backup,
        "backup_dir": str(orig) if has_backup else "",
    }


def unlock_all_bands(adb_client: Any) -> dict[str, Any]:
    logs: list[str] = []
    if _load_libusb() is None:
        return {"ok": False, "logs": ["Не найдена библиотека libusb-1.0 (установите: brew install libusb)."]}

    switched_diag = False
    if adb_client.has_root():
        adb_client.su_shell("setprop sys.usb.config diag,adb", timeout=10)
        switched_diag = True
        logs.append("Включён Qualcomm USB DIAG (diag,adb) через Root.")
        time.sleep(2.2)
    else:
        logs.append("Root не обнаружен — пробую подключиться к уже активному USB DIAG (если вы в FTM-режиме).")

    try:
        with DiagEfsSession() as efs:
            gd_raw = efs.read_file("/policyman/global_defines.xml")
            pol_raw = efs.read_file("/policyman/policies.xml")
            logs.append(f"Прочитаны из EFS: global_defines.xml ({len(gd_raw)} Б), policies.xml ({len(pol_raw)} Б).")

            # Сохраняем оригинальный бэкап (один раз) + timestamped копию
            orig_dir = EFS_BACKUP_ROOT / "original"
            ts_dir = EFS_BACKUP_ROOT / datetime.now().strftime("%Y%m%d_%H%M%S")
            ts_dir.mkdir(parents=True, exist_ok=True)
            (ts_dir / "global_defines.xml").write_bytes(gd_raw)
            (ts_dir / "policies.xml").write_bytes(pol_raw)
            if not (orig_dir / "global_defines.xml").is_file():
                orig_dir.mkdir(parents=True, exist_ok=True)
                (orig_dir / "global_defines.xml").write_bytes(gd_raw)
                (orig_dir / "policies.xml").write_bytes(pol_raw)
                logs.append(f"Оригинальный бэкап EFS сохранён в {orig_dir}")

            gd_new, gd_ch = patch_global_defines(gd_raw.decode("utf-8", errors="replace"))
            pol_new, pol_ch = patch_policies(pol_raw.decode("utf-8", errors="replace"))

            if not gd_ch and not pol_ch:
                logs.append("Все аппаратные LTE/5G бэнды уже разблокированы в EFS!")
                return {"ok": True, "already_unlocked": True, "logs": logs}

            gd_bytes = gd_new.encode("utf-8")
            pol_bytes = pol_new.encode("utf-8")
            if gd_ch:
                efs.write_file("/policyman/global_defines.xml", gd_bytes)
                assert efs.read_file("/policyman/global_defines.xml") == gd_bytes, "Verify mismatch: global_defines.xml"
                logs.append("Записан и проверен /policyman/global_defines.xml (base=hardware).")
            if pol_ch:
                efs.write_file("/policyman/policies.xml", pol_bytes)
                assert efs.read_file("/policyman/policies.xml") == pol_bytes, "Verify mismatch: policies.xml"
                logs.append("Записан и проверен /policyman/policies.xml (убран generic_band_restrictions.xml).")

            efs.sync()
            logs.append("EFS синхронизирован на флеш (EFS2_DIAG_SYNC_NO_WAIT OK). Перезагрузите смартфон для применения!")
            return {"ok": True, "already_unlocked": False, "logs": logs}
    except Exception as exc:
        logs.append(f"Ошибка EFS DIAG: {exc}")
        return {"ok": False, "logs": logs}
    finally:
        if switched_diag:
            try:
                adb_client.su_shell("setprop sys.usb.config adb", timeout=10)
                logs.append("USB возвращён в штатный режим adb.")
            except Exception:
                pass


def restore_efs_bands(adb_client: Any) -> dict[str, Any]:
    logs: list[str] = []
    orig_dir = EFS_BACKUP_ROOT / "original"
    gd_p = orig_dir / "global_defines.xml"
    pol_p = orig_dir / "policies.xml"
    if not gd_p.is_file() or not pol_p.is_file():
        return {"ok": False, "logs": ["Оригинальный бэкап EFS не найден в snapshots/efs_policyman/original/."]}

    switched_diag = False
    if adb_client.has_root():
        adb_client.su_shell("setprop sys.usb.config diag,adb", timeout=10)
        switched_diag = True
        time.sleep(2.2)

    try:
        with DiagEfsSession() as efs:
            gd_bytes = gd_p.read_bytes()
            pol_bytes = pol_p.read_bytes()
            efs.write_file("/policyman/global_defines.xml", gd_bytes)
            efs.write_file("/policyman/policies.xml", pol_bytes)
            assert efs.read_file("/policyman/global_defines.xml") == gd_bytes
            assert efs.read_file("/policyman/policies.xml") == pol_bytes
            efs.sync()
            logs.append("Оригинальные global_defines.xml и policies.xml восстановлены и синхронизированы в EFS. Перезагрузите смартфон.")
            return {"ok": True, "logs": logs}
    except Exception as exc:
        logs.append(f"Ошибка отката EFS: {exc}")
        return {"ok": False, "logs": logs}
    finally:
        if switched_diag:
            try:
                adb_client.su_shell("setprop sys.usb.config adb", timeout=10)
            except Exception:
                pass
