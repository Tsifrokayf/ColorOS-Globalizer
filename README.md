<p align="center">
  <img src="docs/assets/banner.jpg" alt="ColorOS Globalizer" width="100%" style="border-radius: 16px;" />
</p>

# ColorOS Globalizer

Инструмент для максимальной, безопасной и полностью обратимой глобализации китайской **ColorOS 15 / 16 / 17** (OnePlus / OPPO / Realme) — доступен как **веб-версия для ПК прямо в браузере (WebUSB ADB)**, **локальный ПК-сервер** и **автономное Android-приложение (APK)**.

## Быстрые ссылки и скачивание

- **📱 Скачать Android APK (`v1.2.1` · 🦀 Rust Core JNI)**: [**ColorOS-Globalizer-1.2.1.apk**](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.1/ColorOS-Globalizer-1.2.1.apk) · [Страница релиза v1.2.1](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/tag/v1.2.1)
- **🦀 Нативный ПК-бинарник (macOS Apple Silicon, Python не нужен, 2.3 МБ)**: [**coloros-globalizer-macos-arm64**](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0/coloros-globalizer-macos-arm64)
- **🌐 Веб-версия для ПК (без установки программ, WebUSB ADB)**: [**Открыть ColorOS Globalizer Web**](https://tsifrokayf.github.io/ColorOS-Globalizer/app.html)
- **🏠 Главная страница проекта (GitHub Pages)**: [https://tsifrokayf.github.io/ColorOS-Globalizer/](https://tsifrokayf.github.io/ColorOS-Globalizer/)
- **📦 Пак из 288 Global ColorOS 17 + Google APK**: [Release v17.0.1.203](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/tag/v17.0.1.203)
- **🧩 Готовый Root-патч v1.5 (KernelSU-Next / Magisk / APatch)**: [ColorOS-Globalizer-RootPatch.zip](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0/ColorOS-Globalizer-RootPatch.zip)
- **☕ Поддержать проект на кофе**: [**https://pay.cloudtips.ru/p/d783fec6**](https://pay.cloudtips.ru/p/d783fec6)

---

## Возможности

- **288 Global ColorOS 17 + Google APK** (извлечены из официальной Global ColorOS 17 `CPH2911`/`CPH2913_17.0.1.203`): родной глобальный Календарь, Погода, Часы, Калькулятор, Заметки, Файлы, Диктофон, Компас, Боковая панель, Глобальный поиск, Shelf, Браузер, Переводчик, OCR и 48 Google-сервисов.
- **Пресет «Полная замена CN → Global в 1 клик»**: автоматически отключает CN-дубли, обходит `INSTALL_FAILED_CONFLICTING_PROVIDER`, а для системных APK с конфликтом подписи сам собирает и прошивает **KernelSU-Next / Magisk Root Overlay ZIP**.
- **Конструктор Root-патча v1.5 (`ColorOS-Globalizer-RootPatch.zip`)** с живым статусом и удалением в 1 клик:
  - Полный Global GMS Unlock (Assistant/Gemini, Android Auto, Quick Share, Timeline)
  - **Фикс подключения Global-часов (Wear OS / Galaxy Watch / OnePlus Watch / Pixel Watch)** + автозащита `persist.sys.bluetooth.wearcheck_support=true` (исправляет баг Bluetooth A2DP/HFP на OnePlus Buds и наушниках в ColorOS 17)
  - Google Discover на левом экране (`REGION_NAME=IN`, автоотключение конфликтующего `GoogleNewsOnCOS16` на ColorOS 17)
  - Официальный **Global ColorOS 17 Doze Whitelist** (`sys_deviceidle_whitelist.xml` + Telegram, Gmail, Link to Windows, Discord, приложения часов)
  - Официальные **Global App Features** (`ru-RU` для AI Memory ASR + переключатель 5G SA)
  - Безопасный **Extended Desktop Mode** (блокировка AOSP Multi-Desk на внутреннем экране — без крашей лаунчера ColorOS 17) и VoLTE / VoWiFi Carrier Props
- **Встроенные проверенные модули и утилиты в 1 клик** (с автозагрузкой из GitHub Releases):
  - **OP15/16 Hz Unlock v2.0** — универсальный анлок `120 / 144 / 165 / 185 / 195+ Гц` (OnePlus 15 & 16 + OC DTBO) и системлесс **200 Гц DDIC OC (`0xDD` = 199.7 Гц, 0 дропов)** на OnePlus 16 `AA688`, термальный порог `45 °C` с полом `120 Гц`
  - **UFO Hz Test v1.2** — нативный Android-тест герцовки (без Root), реальный VSYNC/TE Hz, пропуски кадров и чёткость
  - **Emula v1.0.53** — эмулятор UID NFC-A карт без Root с **автоматической выдачей `WRITE_SECURE_SETTINGS`, уведомлений и Doze whitelist** при установке
  - **OP16 Desktop Mode v1.1** и **OP16 Wireless ADB v1.1** — LSPosed-модули расширенного внешнего монитора (с защитой Display #0) и постоянного Wi-Fi ADB
  - Также доступны: **Qualcomm EFS LTE/5G band unlock (DIAG)**, `bindhosts`, `ASB V32`, `HapticControl`, `ColorOS AOD Hook`, `volumealert_bypass`, `LuckyTool`, `Oplus Assistant Hook`, `DeepTesting`
- **Безопасный Soft Reboot для KernelSU / Zygisk Next**: использует `/data/adb/ksud soft-reboot` (не ломает Zygisk Next / Vector и зачищает дубли демонов `encored`/`COPG`), с фолбэком на `ctl.restart zygote`.
- **Автопроверка обновлений и уведомления об изменениях**: приложение, ПК-версия и WebUSB автоматически проверяют `docs/updates.json` при запуске — показывают список изменений («Что нового»), присылают Android-уведомления о новых версиях самой программы, RootPatch и всех установленных патчей/APK и умеют обновлять их в 1 клик.
- **Подготовка к разблокировке загрузчика (Deep Testing)**: восстанавливает все 12 CN-сервисов HeyTap/OPPO/OTA и доустанавливает `DeepTesting.apk`.
- **Массовые уведомления и батарея**: включает `POST_NOTIFICATIONS`, AppOps и белый список Doze для всех приложений за 1 клик.
- **Двусторонняя синхронизация ПК ↔ Телефон + Откат (Snapshots)**: все бэкапы (`snapshots/snap_*.json`) и журнал изменённых параметров (`Было → Стало`) синхронизируются между ПК, WebUSB-версией и Android-приложением.
- **Подгрузка тяжёлых Global APK по запросу с GitHub Releases**: сама Android APK весит ~23 МБ и подгружает нужные глобальные APK только по требованию.

## Запуск локальной ПК-версии (🦀 Rust / Python fallback)

### Вариант 1 — Нативный бинарник Rust (рекомендуется, Python не требуется)

```bash
# Собрать из исходников (ПК + опционально Android JNI .so):
./rust/build.sh
./coloros-globalizer
```

Или скачайте готовый бинарник [`coloros-globalizer-macos-arm64`](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0/coloros-globalizer-macos-arm64) из релизов, выдайте `chmod +x` и запустите — веб-интерфейс уже встроен внутрь бинарника.

### Вариант 2 — Python (резервный вариант)

```bash
git clone https://github.com/Tsifrokayf/ColorOS-Globalizer.git
cd ColorOS-Globalizer
python3 server.py
```

Откройте в браузере `http://127.0.0.1:8767`, подключите смартфон по USB с включённой отладкой ADB.

## Сборка Android-версии из исходников (Compose UI + Rust JNI)

Готовый APK можно скачать напрямую: [**ColorOS-Globalizer-1.2.1.apk**](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.1/ColorOS-Globalizer-1.2.1.apk), либо собрать самостоятельно:

```bash
./rust/build.sh           # компилирует libglobalizer_jni.so (arm64-v8a)
cd android
./gradlew assembleRelease
```

## Документация

- Подробный гайд по разблокировке загрузчика и глобализации: [`GUIDE_UNLOCK_AND_GLOBAL.md`](GUIDE_UNLOCK_AND_GLOBAL.md)
