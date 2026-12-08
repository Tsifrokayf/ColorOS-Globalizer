//! Qualcomm DIAG / EFS2 LTE/5G band unlock поверх динамически загружаемой libusb-1.0 (zero link-time dep).
use chrono::Local;
use globalizer_core::scripts::{patch_global_defines_xml, patch_policies_xml};
use libloading::{Library, Symbol};
use serde_json::{json, Value};
use std::ffi::{c_int, c_uchar, c_uint, c_void};
use std::fs;
use std::path::{Path, PathBuf};
use std::ptr;
use std::thread;
use std::time::Duration;

use crate::adb::AdbClient;

#[repr(C)]
struct EndpointDesc {
    b_length: u8,
    b_descriptor_type: u8,
    b_endpoint_address: u8,
    bm_attributes: u8,
    w_max_packet_size: u16,
    b_interval: u8,
    b_refresh: u8,
    b_synch_address: u8,
    extra: *const u8,
    extra_length: c_int,
}

#[repr(C)]
struct InterfaceDesc {
    b_length: u8,
    b_descriptor_type: u8,
    b_interface_number: u8,
    b_alternate_setting: u8,
    b_num_endpoints: u8,
    b_interface_class: u8,
    b_interface_sub_class: u8,
    b_interface_protocol: u8,
    i_interface: u8,
    endpoint: *const EndpointDesc,
    extra: *const u8,
    extra_length: c_int,
}

#[repr(C)]
struct Interface {
    altsetting: *const InterfaceDesc,
    num_altsetting: c_int,
}

#[repr(C)]
struct ConfigDesc {
    b_length: u8,
    b_descriptor_type: u8,
    w_total_length: u16,
    b_num_interfaces: u8,
    b_configuration_value: u8,
    i_configuration: u8,
    bm_attributes: u8,
    max_power: u8,
    interface: *const Interface,
    extra: *const u8,
    extra_length: c_int,
}

#[repr(C)]
struct DeviceDesc {
    b_length: u8,
    b_descriptor_type: u8,
    bcd_usb: u16,
    b_device_class: u8,
    b_device_sub_class: u8,
    b_device_protocol: u8,
    b_max_packet_size0: u8,
    id_vendor: u16,
    id_product: u16,
    bcd_device: u16,
    i_manufacturer: u8,
    i_product: u8,
    i_serial_number: u8,
    b_num_configurations: u8,
}

fn load_libusb() -> Option<Library> {
    let candidates = [
        "/opt/homebrew/lib/libusb-1.0.dylib",
        "/usr/local/lib/libusb-1.0.dylib",
        "libusb-1.0.dylib",
        "libusb-1.0.so.0",
        "libusb-1.0.so",
        "libusb-1.0.dll",
    ];
    for c in candidates {
        if let Ok(lib) = unsafe { Library::new(c) } {
            return Some(lib);
        }
    }
    None
}

fn crc16_hdlc(data: &[u8]) -> u16 {
    let mut crc: u16 = 0xFFFF;
    for &b in data {
        crc ^= b as u16;
        for _ in 0..8 {
            crc = if (crc & 1) != 0 { (crc >> 1) ^ 0x8408 } else { crc >> 1 };
        }
    }
    crc ^ 0xFFFF
}

fn hdlc_enc(payload: &[u8]) -> Vec<u8> {
    let crc = crc16_hdlc(payload);
    let mut raw = Vec::with_capacity(payload.len() + 2);
    raw.extend_from_slice(payload);
    raw.extend_from_slice(&crc.to_le_bytes());
    let mut out = Vec::with_capacity(raw.len() + 8);
    for b in raw {
        if b == 0x7E || b == 0x7D {
            out.push(0x7D);
            out.push(b ^ 0x20);
        } else {
            out.push(b);
        }
    }
    out.push(0x7E);
    out
}

fn hdlc_dec(frame: &[u8]) -> Vec<u8> {
    let mut s = 0;
    let mut e = frame.len();
    while s < e && frame[s] == 0x7E {
        s += 1;
    }
    while e > s && frame[e - 1] == 0x7E {
        e -= 1;
    }
    let mut out = Vec::with_capacity(e - s);
    let mut esc = false;
    for &b in &frame[s..e] {
        if esc {
            out.push(b ^ 0x20);
            esc = false;
        } else if b == 0x7D {
            esc = true;
        } else {
            out.push(b);
        }
    }
    if out.len() >= 2 {
        out.truncate(out.len() - 2);
    }
    out
}

struct DiagEfsSession {
    lib: Library,
    ctx: *mut c_void,
    handle: *mut c_void,
    iface_num: c_int,
    ep_in: u8,
    ep_out: u8,
}

impl DiagEfsSession {
    fn open() -> Result<Self, String> {
        let lib = load_libusb().ok_or_else(|| {
            "Не найдена библиотека libusb-1.0 (macOS: brew install libusb, Linux: libusb-1.0-0).".to_string()
        })?;
        unsafe {
            let init: Symbol<unsafe extern "C" fn(*mut *mut c_void) -> c_int> =
                lib.get(b"libusb_init\0").map_err(|e| e.to_string())?;
            let get_list: Symbol<unsafe extern "C" fn(*mut c_void, *mut *mut *mut c_void) -> isize> =
                lib.get(b"libusb_get_device_list\0").map_err(|e| e.to_string())?;
            let free_list: Symbol<unsafe extern "C" fn(*mut *mut c_void, c_int)> =
                lib.get(b"libusb_free_device_list\0").map_err(|e| e.to_string())?;
            let get_dd: Symbol<unsafe extern "C" fn(*mut c_void, *mut DeviceDesc) -> c_int> =
                lib.get(b"libusb_get_device_descriptor\0").map_err(|e| e.to_string())?;
            let get_cfg: Symbol<unsafe extern "C" fn(*mut c_void, *mut *mut ConfigDesc) -> c_int> =
                lib.get(b"libusb_get_active_config_descriptor\0").map_err(|e| e.to_string())?;
            let free_cfg: Symbol<unsafe extern "C" fn(*mut ConfigDesc)> =
                lib.get(b"libusb_free_config_descriptor\0").map_err(|e| e.to_string())?;
            let open_dev: Symbol<unsafe extern "C" fn(*mut c_void, *mut *mut c_void) -> c_int> =
                lib.get(b"libusb_open\0").map_err(|e| e.to_string())?;
            let claim: Symbol<unsafe extern "C" fn(*mut c_void, c_int) -> c_int> =
                lib.get(b"libusb_claim_interface\0").map_err(|e| e.to_string())?;
            let close_dev: Symbol<unsafe extern "C" fn(*mut c_void)> =
                lib.get(b"libusb_close\0").map_err(|e| e.to_string())?;
            let exit_fn: Symbol<unsafe extern "C" fn(*mut c_void)> =
                lib.get(b"libusb_exit\0").map_err(|e| e.to_string())?;

            let mut ctx: *mut c_void = ptr::null_mut();
            if init(&mut ctx) != 0 {
                return Err("libusb_init failed".into());
            }
            let mut devs: *mut *mut c_void = ptr::null_mut();
            let cnt = get_list(ctx, &mut devs);
            let known_vids: [u16; 4] = [0x22D9, 0x2A70, 0x05C6, 0x18D1];
            let mut found: Option<(*mut c_void, c_int, u8, u8)> = None;

            if cnt > 0 && !devs.is_null() {
                for i in 0..(cnt as usize) {
                    let dev = *devs.add(i);
                    let mut dd: DeviceDesc = std::mem::zeroed();
                    if get_dd(dev, &mut dd) != 0 || !known_vids.contains(&dd.id_vendor) {
                        continue;
                    }
                    let mut cfg: *mut ConfigDesc = ptr::null_mut();
                    if get_cfg(dev, &mut cfg) != 0 || cfg.is_null() {
                        continue;
                    }
                    let n_if = (*cfg).b_num_interfaces as usize;
                    for j in 0..n_if {
                        let iface = &*(*cfg).interface.add(j);
                        if iface.num_altsetting <= 0 || iface.altsetting.is_null() {
                            continue;
                        }
                        let alt = &*iface.altsetting;
                        if alt.b_interface_class == 0xFF
                            && alt.b_interface_sub_class == 0xFF
                            && (alt.b_interface_protocol == 0x30 || alt.b_interface_protocol == 0x00)
                            && alt.b_num_endpoints == 2
                        {
                            let mut ep_in = 0u8;
                            let mut ep_out = 0u8;
                            for k in 0..2usize {
                                let addr = (*alt.endpoint.add(k)).b_endpoint_address;
                                if (addr & 0x80) != 0 {
                                    ep_in = addr;
                                } else {
                                    ep_out = addr;
                                }
                            }
                            if ep_in != 0 && ep_out != 0 {
                                found = Some((dev, alt.b_interface_number as c_int, ep_in, ep_out));
                                break;
                            }
                        }
                    }
                    free_cfg(cfg);
                    if found.is_some() {
                        break;
                    }
                }
            }

            let Some((dev, iface_num, ep_in, ep_out)) = found else {
                if !devs.is_null() {
                    free_list(devs, 1);
                }
                exit_fn(ctx);
                return Err("USB DIAG интерфейс не найден (убедитесь, что смартфон переведён в diag,adb и подключён по USB).".into());
            };

            let mut handle: *mut c_void = ptr::null_mut();
            let orc = open_dev(dev, &mut handle);
            free_list(devs, 1);
            if orc != 0 || handle.is_null() {
                exit_fn(ctx);
                return Err("Не удалось открыть USB DIAG устройство.".into());
            }
            if claim(handle, iface_num) != 0 {
                close_dev(handle);
                exit_fn(ctx);
                return Err(format!("Не удалось захватить USB DIAG интерфейс {iface_num}."));
            }

            Ok(Self { lib, ctx, handle, iface_num, ep_in, ep_out })
        }
    }

    fn xfer(&self, cmd: &[u8], timeout_ms: u32) -> Result<Vec<u8>, String> {
        let mut pkt = hdlc_enc(cmd);
        unsafe {
            let bulk: Symbol<unsafe extern "C" fn(*mut c_void, c_uchar, *mut c_uchar, c_int, *mut c_int, c_uint) -> c_int> =
                self.lib.get(b"libusb_bulk_transfer\0").map_err(|e| e.to_string())?;
            let mut tr: c_int = 0;
            let rc = bulk(self.handle, self.ep_out, pkt.as_mut_ptr(), pkt.len() as c_int, &mut tr, timeout_ms);
            if rc != 0 {
                return Err(format!("DIAG USB write error: {rc}"));
            }
            let mut acc = Vec::new();
            let mut buf = vec![0u8; 8192];
            loop {
                let mut tr2: c_int = 0;
                let rc2 = bulk(self.handle, self.ep_in, buf.as_mut_ptr(), buf.len() as c_int, &mut tr2, timeout_ms);
                if rc2 != 0 {
                    return Err(format!("DIAG USB read error: {rc2}"));
                }
                if tr2 > 0 {
                    acc.extend_from_slice(&buf[..tr2 as usize]);
                }
                if acc.last() == Some(&0x7E) {
                    break;
                }
            }
            Ok(hdlc_dec(&acc))
        }
    }

    fn read_file(&self, path: &str) -> Result<Vec<u8>, String> {
        let mut req = Vec::with_capacity(12 + path.len() + 1);
        req.extend_from_slice(&[0x4B, 0x13, 0x02, 0x00]);
        req.extend_from_slice(&0u32.to_le_bytes());
        req.extend_from_slice(&0u32.to_le_bytes());
        req.extend_from_slice(path.as_bytes());
        req.push(0);
        let r = self.xfer(&req, 3000)?;
        if r.len() < 12 {
            return Err(format!("EFS open(read) short response for {path}"));
        }
        let fd = i32::from_le_bytes(r[4..8].try_into().unwrap());
        let err = i32::from_le_bytes(r[8..12].try_into().unwrap());
        if err != 0 || fd < 0 {
            return Err(format!("EFS open(read) {path} failed: err={err}"));
        }
        let mut data = Vec::new();
        let mut off = 0u32;
        let res = (|| {
            loop {
                let mut rr = Vec::with_capacity(16);
                rr.extend_from_slice(&[0x4B, 0x13, 0x04, 0x00]);
                rr.extend_from_slice(&fd.to_le_bytes());
                rr.extend_from_slice(&512u32.to_le_bytes());
                rr.extend_from_slice(&off.to_le_bytes());
                let ans = self.xfer(&rr, 3000)?;
                if ans.len() < 20 {
                    return Err(format!("EFS read short response for {path}"));
                }
                let nread = i32::from_le_bytes(ans[12..16].try_into().unwrap());
                let e2 = i32::from_le_bytes(ans[16..20].try_into().unwrap());
                if e2 != 0 {
                    return Err(format!("EFS read {path} failed: err={e2}"));
                }
                if nread <= 0 {
                    break;
                }
                let n = nread as usize;
                data.extend_from_slice(&ans[20..20 + n]);
                off += nread as u32;
            }
            Ok(())
        })();
        let mut cr = Vec::with_capacity(8);
        cr.extend_from_slice(&[0x4B, 0x13, 0x03, 0x00]);
        cr.extend_from_slice(&fd.to_le_bytes());
        let _ = self.xfer(&cr, 3000);
        res?;
        Ok(data)
    }

    fn write_file(&self, path: &str, data: &[u8]) -> Result<(), String> {
        let mut req = Vec::with_capacity(12 + path.len() + 1);
        req.extend_from_slice(&[0x4B, 0x13, 0x02, 0x00]);
        req.extend_from_slice(&0x0241u32.to_le_bytes());
        req.extend_from_slice(&0o777u32.to_le_bytes());
        req.extend_from_slice(path.as_bytes());
        req.push(0);
        let r = self.xfer(&req, 3000)?;
        if r.len() < 12 {
            return Err(format!("EFS open(write) short response for {path}"));
        }
        let fd = i32::from_le_bytes(r[4..8].try_into().unwrap());
        let err = i32::from_le_bytes(r[8..12].try_into().unwrap());
        if err != 0 || fd < 0 {
            return Err(format!("EFS open(write) {path} failed: err={err}"));
        }
        let res = (|| {
            let mut off = 0usize;
            while off < data.len() {
                let end = (off + 512).min(data.len());
                let chunk = &data[off..end];
                let mut wr = Vec::with_capacity(12 + chunk.len());
                wr.extend_from_slice(&[0x4B, 0x13, 0x05, 0x00]);
                wr.extend_from_slice(&fd.to_le_bytes());
                wr.extend_from_slice(&(off as u32).to_le_bytes());
                wr.extend_from_slice(chunk);
                let ans = self.xfer(&wr, 3000)?;
                if ans.len() < 20 {
                    return Err(format!("EFS write short response for {path}"));
                }
                let nw = i32::from_le_bytes(ans[12..16].try_into().unwrap());
                let e2 = i32::from_le_bytes(ans[16..20].try_into().unwrap());
                if e2 != 0 || nw as usize != chunk.len() {
                    return Err(format!("EFS write {path} off={off} err={e2}"));
                }
                off = end;
            }
            Ok(())
        })();
        let mut cr = Vec::with_capacity(8);
        cr.extend_from_slice(&[0x4B, 0x13, 0x03, 0x00]);
        cr.extend_from_slice(&fd.to_le_bytes());
        let _ = self.xfer(&cr, 3000);
        res
    }

    fn sync(&self) -> Result<(), String> {
        let req = [0x4B, 0x13, 0x30, 0x00, 0x01, 0x00, b'/', 0x00];
        let _ = self.xfer(&req, 3000)?;
        Ok(())
    }
}

impl Drop for DiagEfsSession {
    fn drop(&mut self) {
        unsafe {
            if let Ok(rel) = self.lib.get::<unsafe extern "C" fn(*mut c_void, c_int) -> c_int>(b"libusb_release_interface\0") {
                if !self.handle.is_null() && self.iface_num >= 0 {
                    rel(self.handle, self.iface_num);
                }
            }
            if let Ok(close_dev) = self.lib.get::<unsafe extern "C" fn(*mut c_void)>(b"libusb_close\0") {
                if !self.handle.is_null() {
                    close_dev(self.handle);
                }
            }
            if let Ok(exit_fn) = self.lib.get::<unsafe extern "C" fn(*mut c_void)>(b"libusb_exit\0") {
                if !self.ctx.is_null() {
                    exit_fn(self.ctx);
                }
            }
        }
    }
}

fn efs_backup_root(base_dir: &Path) -> PathBuf {
    base_dir.join("snapshots/efs_policyman")
}

pub fn get_efs_status(base_dir: &Path) -> Value {
    let orig = efs_backup_root(base_dir).join("original");
    let has_backup = orig.join("global_defines.xml").is_file() && orig.join("policies.xml").is_file();
    json!({
        "libusb_available": load_libusb().is_some(),
        "has_backup": has_backup,
        "backup_dir": if has_backup { orig.to_string_lossy().into_owned() } else { String::new() },
    })
}

pub fn unlock_all_bands(client: &AdbClient) -> Value {
    let mut logs = Vec::new();
    if load_libusb().is_none() {
        return json!({"ok": false, "logs": ["Не найдена библиотека libusb-1.0 (brew install libusb)."]});
    }
    let mut switched = false;
    if client.has_root() {
        let _ = client.su_shell("setprop sys.usb.config diag,adb");
        switched = true;
        logs.push("Включён Qualcomm USB DIAG (diag,adb) через Root.".into());
        thread::sleep(Duration::from_millis(2200));
    } else {
        logs.push("Root не обнаружен — пробую подключиться к уже активному USB DIAG.".into());
    }

    let result = (|| -> Result<Value, String> {
        let efs = DiagEfsSession::open()?;
        let gd_raw = efs.read_file("/policyman/global_defines.xml")?;
        let pol_raw = efs.read_file("/policyman/policies.xml")?;
        logs.push(format!("Прочитаны из EFS: global_defines.xml ({} Б), policies.xml ({} Б).", gd_raw.len(), pol_raw.len()));

        let root = efs_backup_root(&client.base_dir);
        let orig = root.join("original");
        let ts_dir = root.join(Local::now().format("%Y%m%d_%H%M%S").to_string());
        let _ = fs::create_dir_all(&ts_dir);
        let _ = fs::write(ts_dir.join("global_defines.xml"), &gd_raw);
        let _ = fs::write(ts_dir.join("policies.xml"), &pol_raw);
        if !orig.join("global_defines.xml").is_file() {
            let _ = fs::create_dir_all(&orig);
            let _ = fs::write(orig.join("global_defines.xml"), &gd_raw);
            let _ = fs::write(orig.join("policies.xml"), &pol_raw);
            logs.push(format!("Оригинальный бэкап EFS сохранён в {}", orig.display()));
        }

        let (gd_new, gd_ch) = patch_global_defines_xml(&String::from_utf8_lossy(&gd_raw));
        let (pol_new, pol_ch) = patch_policies_xml(&String::from_utf8_lossy(&pol_raw));
        if !gd_ch && !pol_ch {
            logs.push("Все аппаратные LTE/5G бэнды уже разблокированы в EFS!".into());
            return Ok(json!({"ok": true, "already_unlocked": true, "logs": logs}));
        }
        if gd_ch {
            efs.write_file("/policyman/global_defines.xml", gd_new.as_bytes())?;
            if efs.read_file("/policyman/global_defines.xml")? != gd_new.as_bytes() {
                return Err("Verify mismatch: global_defines.xml".into());
            }
            logs.push("Записан и проверен /policyman/global_defines.xml (base=hardware).".into());
        }
        if pol_ch {
            efs.write_file("/policyman/policies.xml", pol_new.as_bytes())?;
            if efs.read_file("/policyman/policies.xml")? != pol_new.as_bytes() {
                return Err("Verify mismatch: policies.xml".into());
            }
            logs.push("Записан и проверен /policyman/policies.xml (убран generic_band_restrictions.xml).".into());
        }
        efs.sync()?;
        logs.push("EFS синхронизирован на флеш (SYNC OK). Перезагрузите смартфон!".into());
        Ok(json!({"ok": true, "already_unlocked": false, "logs": logs}))
    })();

    if switched {
        let _ = client.su_shell("setprop sys.usb.config adb");
        logs.push("USB возвращён в штатный режим adb.".into());
    }
    match result {
        Ok(mut v) => {
            if let Some(arr) = v.get_mut("logs").and_then(|x| x.as_array_mut()) {
                if switched {
                    arr.push(json!("USB возвращён в штатный режим adb."));
                }
            }
            v
        }
        Err(e) => {
            logs.push(format!("Ошибка EFS DIAG: {e}"));
            json!({"ok": false, "logs": logs})
        }
    }
}

pub fn restore_efs_bands(client: &AdbClient) -> Value {
    let mut logs = Vec::new();
    let orig = efs_backup_root(&client.base_dir).join("original");
    let gd_p = orig.join("global_defines.xml");
    let pol_p = orig.join("policies.xml");
    if !gd_p.is_file() || !pol_p.is_file() {
        return json!({"ok": false, "logs": ["Оригинальный бэкап EFS не найден в snapshots/efs_policyman/original/."]});
    }
    let mut switched = false;
    if client.has_root() {
        let _ = client.su_shell("setprop sys.usb.config diag,adb");
        switched = true;
        thread::sleep(Duration::from_millis(2200));
    }
    let res = (|| -> Result<(), String> {
        let efs = DiagEfsSession::open()?;
        let gd = fs::read(&gd_p).map_err(|e| e.to_string())?;
        let pol = fs::read(&pol_p).map_err(|e| e.to_string())?;
        efs.write_file("/policyman/global_defines.xml", &gd)?;
        efs.write_file("/policyman/policies.xml", &pol)?;
        if efs.read_file("/policyman/global_defines.xml")? != gd || efs.read_file("/policyman/policies.xml")? != pol {
            return Err("Verify mismatch during EFS restore".into());
        }
        efs.sync()?;
        logs.push("Оригинальные global_defines.xml и policies.xml восстановлены и синхронизированы в EFS.".into());
        Ok(())
    })();
    if switched {
        let _ = client.su_shell("setprop sys.usb.config adb");
    }
    match res {
        Ok(()) => json!({"ok": true, "logs": logs}),
        Err(e) => {
            logs.push(format!("Ошибка отката EFS: {e}"));
            json!({"ok": false, "logs": logs})
        }
    }
}
