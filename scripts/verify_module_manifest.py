#!/usr/bin/env python3
"""Garante que o manifesto do módulo nativo declara o listener e as permissões de mídia.

O android/ gerado pelo Expo fica fora do git. Builds no Windows sem `expo prebuild`
ainda mesclam este manifesto via Manifest Merger do Gradle — desde que o módulo
esteja instalado (`npm install` após o git pull). Sem estas entradas, o APK pode
ficar sem o NotificationListenerService ou sem READ_MEDIA_* / MANAGE_EXTERNAL_STORAGE.
"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "modules/otherside-notification-capture/android/src/main/AndroidManifest.xml"

REQUIRED_PERMISSIONS = (
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.ACCESS_NETWORK_STATE",
)

REQUIRED_SERVICE = "br.com.otherside.notificationcapture.OtherSideNotificationCaptureService"
REQUIRED_ACTION = "android.service.notification.NotificationListenerService"


def main() -> int:
    if not MANIFEST.is_file():
        print(f"FAIL: manifesto ausente: {MANIFEST}", file=sys.stderr)
        return 1

    text = MANIFEST.read_text(encoding="utf-8")
    missing: list[str] = []

    for permission in REQUIRED_PERMISSIONS:
        if permission not in text:
            missing.append(f"permission {permission}")

    if REQUIRED_SERVICE not in text:
        missing.append(f"service {REQUIRED_SERVICE}")
    if REQUIRED_ACTION not in text:
        missing.append(f"intent-filter action {REQUIRED_ACTION}")
    if "<application" not in text:
        missing.append("application element")

    if missing:
        print("FAIL: manifesto do módulo incompleto:", file=sys.stderr)
        for item in missing:
            print(f"  - {item}", file=sys.stderr)
        return 1

    print(f"OK: {MANIFEST.relative_to(ROOT)} declara listener e permissões de mídia.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
