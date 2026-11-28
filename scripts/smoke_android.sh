#!/usr/bin/env bash
set -euo pipefail
APK=${1:?Informe o caminho do APK}
PACKAGE=br.com.otherside
OUTPUT=${2:-smoke-output}
mkdir -p "$OUTPUT"
adb wait-for-device
adb install -r "$APK"
adb logcat -c
# Nenhum Metro roda neste job; rede desativada para provar o uso do bundle local.
adb shell svc wifi disable
adb shell svc data disable
# O emulador às vezes cobre o app com "Pixel Launcher isn't responding".
# O dump pega só essa janela e o teste falha mesmo com a tela do OtherSide pronta.
# ANR do próprio OtherSide não é fechado: aí o teste deve falhar.
dismiss_foreign_anr() {
  local xml=$1
  grep -Eq "isn't responding|não está respondendo" "$xml" || return 1
  grep -q 'OtherSide' "$xml" && return 1
  local bounds x1 y1 x2 y2
  bounds=$(sed -n 's/.*resource-id="android:id\/aerr_close"[^>]*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' "$xml" | head -1)
  if [ -n "$bounds" ]; then
    read -r x1 y1 x2 y2 <<<"$bounds"
    adb shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 ))
  fi
  return 0
}

pull_window() {
  local dest=$1
  adb shell uiautomator dump /sdcard/otherside-window.xml >/dev/null 2>&1 || return 1
  adb pull /sdcard/otherside-window.xml "$dest" >/dev/null 2>&1 || return 1
}

adb shell am force-stop "$PACKAGE"
adb shell am start -W -n "$PACKAGE/.MainActivity"
for attempt in $(seq 1 30); do
  sleep 2
  pull_window "$OUTPUT/window.xml" || continue
  if dismiss_foreign_anr "$OUTPUT/window.xml"; then
    continue
  fi
  if grep -q 'Mensagens preservadas' "$OUTPUT/window.xml"; then
    adb shell am force-stop "$PACKAGE"
    adb shell am start -W -n "$PACKAGE/.MainActivity"
    for relaunch in $(seq 1 8); do
      sleep 2
      pull_window "$OUTPUT/window-relaunch.xml" || continue
      if dismiss_foreign_anr "$OUTPUT/window-relaunch.xml"; then
        continue
      fi
      if grep -q 'Mensagens preservadas' "$OUTPUT/window-relaunch.xml"; then
        adb exec-out screencap -p > "$OUTPUT/screen.png"
        adb logcat -d > "$OUTPUT/logcat.txt"
        printf '%s\n' 'ANDROID_SMOKE_OK: tela inicial abriu e reabriu sem Metro ou rede.'
        exit 0
      fi
      printf 'Aguardando reabertura, tentativa %s/8\n' "$relaunch"
    done
    adb exec-out screencap -p > "$OUTPUT/screen.png"
    adb logcat -d > "$OUTPUT/logcat.txt"
    printf '%s\n' 'ANDROID_SMOKE_FAILED: a tela não voltou depois de reabrir.' >&2
    exit 1
  fi
  printf 'Aguardando interface, tentativa %s/30\n' "$attempt"
done
adb exec-out screencap -p > "$OUTPUT/screen.png"
adb logcat -d > "$OUTPUT/logcat.txt"
printf '%s\n' 'ANDROID_SMOKE_FAILED: interface não abriu.' >&2
exit 1
