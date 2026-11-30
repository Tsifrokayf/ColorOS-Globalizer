# Полный гайд: Разблокировка загрузчика, Root-патчи и глобализация ColorOS 16 / 17 (OnePlus / OPPO)

## Часть 1. Подготовка к разблокировке загрузчика (Deep Testing)

Китайские OnePlus/OPPO (ColorOS CN) требуют одобрения заявки через **Deep Testing** и привязанный аккаунт HeyTap/OnePlus.

### Шаг 1. Восстановите системные сервисы аккаунта
Если вы ранее делали деблоат, Deep Testing будет выдавать ошибку сети или «аккаунт не найден».
В **ColorOS Globalizer** нажмите пресет **«Подготовка к разблокировке загрузчика (Deep Testing + Аккаунт)»** — он автоматически:
- восстановит `com.oplus.account`, `com.heytap.vip`, `com.heytap.cloud`, `com.heytap.openid`, `com.heytap.htms`, `com.heytap.mcs`, `com.heytap.market`, `com.coloros.findmyphone`, `com.oplus.ota`, `com.oplus.sau`;
- установит встроенный **`DeepTesting.apk`** (`com.coloros.deeptesting`, вытянут с OnePlus 16);
- снимет ограничения батареи и включит уведомления для Deep Testing и аккаунта.

### Шаг 2. Регистрация аккаунта и подача заявки
1. Откройте **Настройки → Вход в аккаунт HeyTap / OnePlus** и войдите в аккаунт (лучше использовать китайский регион аккаунта или аккаунт, зарегистрированный через DeepTest 2.0).
2. Откройте **Для разработчиков** и включите:
   - **Заводская разблокировка (OEM Unlocking)**
   - **Отладка по USB**
3. Запустите **Deep Testing** → **Подать заявку (Apply)**.
   - Альтернатива с ПК: используйте **DeepTest 2.0** (`github.com/koaaN/DeepTest2.0` или `github.com/mikoker/deeptest`) для подачи/проверки заявки по протоколу HeyTap.
4. Дождитесь статуса **Одобрено (Application approved)** и нажмите **Запустить глубокое тестирование (Start in-depth test)** — телефон перезагрузится в режим Fastboot.

### Шаг 3. Разблокировка в Fastboot (удалит все данные!)
Сделайте бэкап важных данных, затем на ПК выполните:
```bash
fastboot devices
fastboot flashing unlock
```
На экране смартфона кнопками громкости выберите **UNLOCK THE BOOTLOADER** и подтвердите кнопкой питания. Смартфон сделает сброс и загрузится с разблокированным загрузчиком.

---

## Часть 2. Если загрузчик заблокирован: Временный Root (OnePlus 16 PYB110)
На OnePlus 16 (`PYB110`, ColorOS 17) можно получить временный LKM Root (KernelSU-Next) **без разблокировки загрузчика**:
1. Установите `Stellar` (`roro.stellar.manager`), `OneKeyJB` (`dev.onekey.jb`) и `KernelSU-Next` (`com.rifsxd.ksunext`).
2. Запустите сервер Stellar по ADB и авторизуйте OneKeyJB в Stellar.
3. Запустите взлом в OneKeyJB (2–6 минут) → мягкая перезагрузка → активен `su` и KernelSU-Next (все модули в `/data/adb/modules/` подхватываются автоматически).

---

## Часть 3. Root-патчи для максимальной глобализации
Во вкладке **«Root-патчи»** в ColorOS Globalizer можно в один клик собрать и установить Magisk / KernelSU-Next / APatch ZIP-модуль **`ColorOS-Globalizer-RootPatch.zip`**, который делает:
1. **Полный Global GMS Unlock** (как `coloros_global_gms`): подменяет через `mount --bind` файлы `/my_product/etc/permissions/oplus_google_cn_gms_features.xml`, `oplus.feature.control_cn_gms.xml`, `/my_product/etc/config/sys_gms_download_app_whitelist.xml` и сбрасывает `persist.sys.oplus.gservicesRestricted=0`. После этого полноценно работают **Google Assistant / Gemini**, **Android Auto**, **Quick Share**, **История местоположений (Timeline)** и **Цифровое благополучие**.
2. **Google Discover на левом экране** (вместо китайского Breeno Feed): подменяет `com.android.launcher.REGION_NAME=IN` в `/my_region/etc/extension/com.oplus.app-features.xml` (аналог `AddOn-GoogleNews.zip`).
3. **Расширенный Desktop Mode**: включает `oplus.software.display_extended_mode`.
4. **Опционально 5G / VoLTE / VoWiFi**: выставляет carrier-флаги `persist.dbg.ims_volte_enable=1` и `wfc_avail_ovr=1`.

Дополнительно в `bundled_apks/` уже лежат готовые инструменты:
- `AddOn-GoogleNews.zip` — отдельный модуль для Google Discover.
- `LSPosed-v2.0.2-7668-release.zip` + `Lsposed-manager.apk` — фреймворк Xposed для Zygisk.
- `LuckyTool_v1.3.4.20950.apk` — главный LSPosed-модуль тонкой настройки ColorOS.
- `Oplus+Assistant+Hook.apk` — перехват вызова ассистента ColorOS на Google / Gemini.

---

## Часть 4. Где достать Global ColorOS 17 / OxygenOS 17 и Global APK

- **Полные прошивки OxygenOS 16/17 / ColorOS Global (OTA ZIP)**:
  - Приложение **Oxygen Updater** (Google Play / `oxygenupdater.com`) — скачивает официальные Full OTA ZIP с серверов OnePlus/OPPO.
  - Тема устройства на **4PDA** (раздел *OnePlus → Прошивки*) и **XDA Forums** — ссылки на Full OTA и готовые паки Global APK.
  - Утилита **`payload-dumper-go`** (`github.com/ssut/payload-dumper-go`) — распаковывает `payload.bin` из OTA ZIP, откуда из `my_stock` / `system_ext` / `product` извлекаются оригинальные Global APK. Распакованную папку (или ZIP с APK) можно указать прямо во вкладке **«Замена APK»** в ColorOS Globalizer — он сам найдёт и сопоставит все глобальные пакеты.
- **Отдельные проверенные Global APK**:
  - **APKMirror** (`apkmirror.com`): *Google Phone*, *Google Contacts*, *Google Messages*, *Google Assistant / Gemini*, *Android Auto*, *OnePlus Shelf (Global)*, *Microsoft Link to Windows*, *Gboard*, *Google Calendar*, *Digital Wellbeing*.
- **Инструменты Root / Unlock**:
  - **KernelSU-Next**: `github.com/KernelSU-Next/KernelSU-Next`
  - **Zygisk Next**: `github.com/Dr-TSNG/ZygiskNext`
  - **LSPosed (JingMatrix / Vector)**: `github.com/JingMatrix/LSPosed`
  - **LuckyTool**: `github.com/Xposed-Modules-Repo/com.luckyzyx.luckytool`
  - **DeepTest 2.0**: `github.com/koaaN/DeepTest2.0`
