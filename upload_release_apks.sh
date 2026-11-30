#!/usr/bin/env bash
set -euo pipefail

# Скрипт для загрузки Android APK и рекомендованных Global ColorOS 17 APK в GitHub Releases
# Предварительно выполните: gh auth login

ADB="${ADB:-/Users/tsifrokayf/Library/Android/sdk/platform-tools/adb}"
TAG="v17.0.1.203"
TMP_DIR="/tmp/cg_release_upload"
mkdir -p "$TMP_DIR"

echo "=== 1. Создание/обновление релиза v1.0.0 с Android APK ==="
gh release create v1.0.0 /Users/tsifrokayf/Desktop/OnePlus16/ColorOS-Globalizer-1.0.0.apk \
  --title "ColorOS Globalizer v1.0.0 (Android + PC)" \
  --notes "Автономная Android-версия ColorOS Globalizer + двусторонняя синхронизация с ПК." \
  2>/dev/null || gh release upload v1.0.0 /Users/tsifrokayf/Desktop/OnePlus16/ColorOS-Globalizer-1.0.0.apk --clobber

echo "=== 2. Создание релиза $TAG для подгрузки Global ColorOS 17 APK ==="
gh release create "$TAG" --title "Global ColorOS 17 APKs ($TAG)" \
  --notes "Рекомендованные Global ColorOS 17 APK для подгрузки по требованию в ColorOS Globalizer." \
  2>/dev/null || true

REC_FILES=(
  Calendar.apk
  OppoWeather2.apk
  OppoWeatherService.apk
  Clock.apk
  Calculator2.apk
  OppoNote2.apk
  FileManager.apk
  NewSoundRecorder.apk
  OppoCompass2.apk
  SmartSideBar.apk
  GlobalSearch.apk
  AssistantScreen.apk
  Browser.apk
  OppoTranslation.apk
  OcrScanner.apk
)

for f in "${REC_FILES[@]}"; do
  echo "Pulling & uploading $f..."
  $ADB pull "/sdcard/ColorOS-Globalizer/global_apks/$f" "$TMP_DIR/$f" >/dev/null
  gh release upload "$TAG" "$TMP_DIR/$f" --clobber
  rm -f "$TMP_DIR/$f"
done

rm -rf "$TMP_DIR"
echo "Готово! Все рекомендованные Global APK загружены в GitHub Release $TAG."
