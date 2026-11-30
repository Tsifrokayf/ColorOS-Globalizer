# ColorOS Globalizer

Инструмент для максимальной, безопасной и полностью обратимой глобализации китайской **ColorOS 17** (OnePlus / OPPO / Realme) — доступен как **ПК-версия (Web UI + ADB)** и как **автономное Android-приложение (APK)**.

## Возможности

- **288 Global ColorOS 17 + Google APK** (извлечены из официальной Global ColorOS 17 `CPH2911`/`CPH2913_17.0.1.203`): родной глобальный Календарь, Погода, Часы, Калькулятор, Заметки, Файлы, Диктофон, Компас, Боковая панель, Глобальный поиск, Shelf, Браузер, Переводчик, OCR и Google-сервисы.
- **Пресет «Полная замена CN → Global в 1 клик»**: автоматически отключает CN-дубли, обходит `INSTALL_FAILED_CONFLICTING_PROVIDER`, а для системных APK с конфликтом подписи сам собирает и прошивает **KernelSU-Next / Magisk Root Overlay ZIP**.
- **Конструктор Root-патча (`ColorOS-Globalizer-RootPatch.zip`)**:
  - Полный Global GMS Unlock (Assistant/Gemini, Android Auto, Quick Share, Timeline)
  - Google Discover на левом экране (`REGION_NAME=IN`)
  - Официальный **Global ColorOS 17 Doze Whitelist** (`sys_deviceidle_whitelist.xml` + Telegram, Gmail, Link to Windows, Discord)
  - Официальные **Global App Features** (`ru-RU` для AI Memory ASR + переключатель 5G SA)
  - Extended Desktop Mode и VoLTE / VoWiFi Carrier Props
- **Подготовка к разблокировке загрузчика (Deep Testing)**: восстанавливает все CN-сервисы HeyTap/OPPO/OTA и доустанавливает `DeepTesting.apk`.
- **Массовые уведомления и батарея**: включает `POST_NOTIFICATIONS`, AppOps и белый список Doze для всех приложений за 1 клик.
- **Двусторонняя синхронизация ПК ↔ Телефон + Откат (Snapshots)**: все бэкапы (`snapshots/snap_*.json`) и журнал изменённых параметров (`Было → Стало`) синхронизируются между ПК и Android-приложением.
- **Подгрузка тяжёлых Global APK по запросу с GitHub Releases**: сама Android APK весит ~22 МБ и подгружает нужные глобальные APK только по требованию.

## Быстрый старт (ПК — macOS / Linux / Windows)

```bash
git clone https://github.com/<USERNAME>/ColorOS-Globalizer.git
cd ColorOS-Globalizer
python3 server.py
```

Откройте в браузере `http://127.0.0.1:8767`, подключите смартфон по USB с включённой отладкой ADB.

## Android-версия (APK)

Скачайте `ColorOS-Globalizer-1.0.0.apk` из раздела **Releases** или соберите из папки `android/`:

```bash
cd android
./gradlew assembleRelease
```

## Ссылки и гайд

- Подробный гайд по разблокировке и глобализации: [`GUIDE_UNLOCK_AND_GLOBAL.md`](GUIDE_UNLOCK_AND_GLOBAL.md)
- Веб-страница проекта (GitHub Pages): `docs/index.html`
- ☕ Поддержать разработку (На кофе): [https://pay.cloudtips.ru/p/d783fec6](https://pay.cloudtips.ru/p/d783fec6)
