<p align="center">
  <img src="docs/assets/banner.jpg" alt="ColorOS Globalizer" width="100%" style="border-radius: 16px;" />
</p>

# ColorOS Globalizer

Инструмент для максимальной, безопасной и полностью обратимой глобализации китайской **ColorOS 15 / 16 / 17** (OnePlus / OPPO / Realme) — доступен как **веб-версия для ПК прямо в браузере (WebUSB ADB)**, **локальный ПК-сервер** и **автономное Android-приложение (APK)**.

## Быстрые ссылки и скачивание

- **📱 Скачать Android APK (`ColorOS-Globalizer-1.0.0.apk`)**: [**Прямая загрузка APK**](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0/ColorOS-Globalizer-1.0.0.apk) · [Страница релиза v1.0.0](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/tag/v1.0.0)
- **🌐 Веб-версия для ПК (без установки программ, WebUSB ADB)**: [**Открыть ColorOS Globalizer Web**](https://tsifrokayf.github.io/ColorOS-Globalizer/app.html)
- **🏠 Главная страница проекта (GitHub Pages)**: [https://tsifrokayf.github.io/ColorOS-Globalizer/](https://tsifrokayf.github.io/ColorOS-Globalizer/)
- **📦 Пак из 288 Global ColorOS 17 + Google APK**: [Release v17.0.1.203](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/tag/v17.0.1.203)
- **🧩 Готовый Root-патч (KernelSU-Next / Magisk / APatch)**: [ColorOS-Globalizer-RootPatch.zip](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0/ColorOS-Globalizer-RootPatch.zip)
- **☕ Поддержать проект на кофе**: [**https://pay.cloudtips.ru/p/d783fec6**](https://pay.cloudtips.ru/p/d783fec6)

---

## Возможности

- **288 Global ColorOS 17 + Google APK** (извлечены из официальной Global ColorOS 17 `CPH2911`/`CPH2913_17.0.1.203`): родной глобальный Календарь, Погода, Часы, Калькулятор, Заметки, Файлы, Диктофон, Компас, Боковая панель, Глобальный поиск, Shelf, Браузер, Переводчик, OCR и 48 Google-сервисов.
- **Пресет «Полная замена CN → Global в 1 клик»**: автоматически отключает CN-дубли, обходит `INSTALL_FAILED_CONFLICTING_PROVIDER`, а для системных APK с конфликтом подписи сам собирает и прошивает **KernelSU-Next / Magisk Root Overlay ZIP**.
- **Конструктор Root-патча (`ColorOS-Globalizer-RootPatch.zip`)** с живым статусом и удалением в 1 клик:
  - Полный Global GMS Unlock (Assistant/Gemini, Android Auto, Quick Share, Timeline)
  - **Фикс подключения Global-часов (Wear OS / Galaxy Watch / OnePlus Watch / Pixel Watch)**
  - Google Discover на левом экране (`REGION_NAME=IN`)
  - Официальный **Global ColorOS 17 Doze Whitelist** (`sys_deviceidle_whitelist.xml` + Telegram, Gmail, Link to Windows, Discord, приложения часов)
  - Официальные **Global App Features** (`ru-RU` для AI Memory ASR + переключатель 5G SA)
  - Extended Desktop Mode и VoLTE / VoWiFi Carrier Props
- **Подготовка к разблокировке загрузчика (Deep Testing)**: восстанавливает все 12 CN-сервисов HeyTap/OPPO/OTA и доустанавливает `DeepTesting.apk`.
- **Массовые уведомления и батарея**: включает `POST_NOTIFICATIONS`, AppOps и белый список Doze для всех приложений за 1 клик.
- **Двусторонняя синхронизация ПК ↔ Телефон + Откат (Snapshots)**: все бэкапы (`snapshots/snap_*.json`) и журнал изменённых параметров (`Было → Стало`) синхронизируются между ПК, WebUSB-версией и Android-приложением.
- **Подгрузка тяжёлых Global APK по запросу с GitHub Releases**: сама Android APK весит ~23 МБ и подгружает нужные глобальные APK только по требованию.

## Запуск локальной ПК-версии (macOS / Linux / Windows)

```bash
git clone https://github.com/Tsifrokayf/ColorOS-Globalizer.git
cd ColorOS-Globalizer
python3 server.py
```

Откройте в браузере `http://127.0.0.1:8767`, подключите смартфон по USB с включённой отладкой ADB.

## Сборка Android-версии из исходников

Готовый APK можно скачать напрямую: [**ColorOS-Globalizer-1.0.0.apk**](https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0/ColorOS-Globalizer-1.0.0.apk), либо собрать самостоятельно:

```bash
cd android
./gradlew assembleRelease
```

## Документация

- Подробный гайд по разблокировке загрузчика и глобализации: [`GUIDE_UNLOCK_AND_GLOBAL.md`](GUIDE_UNLOCK_AND_GLOBAL.md)
