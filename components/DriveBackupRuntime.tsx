import { useEffect } from 'react';
import { AppState, Platform } from 'react-native';

import {
  addGalleryChangedListener,
  addMessageOverflowListener,
  addWhatsAppVideoReadyListener,
  isNativeAvailable,
  isOnWifi,
  startAudioPreservation,
  startGalleryWatch,
} from '@otherside/notification-capture';

import { readBackupSettings } from '@/lib/backupSettings';
import { registerDriveSync } from '@/lib/backgroundSync';
import { syncNow } from '@/lib/driveBackup';
import { configureGoogleDrive, isDriveConnected } from '@/lib/googleDrive';

/** Pausa antes do backup, para a primeira tela desenhar e responder antes. */
const BOOT_DELAY_MS = 2_000;

/**
 * Mantém o backup vivo fora da tela de Ajustes.
 * Foto nova dispara um lote da galeria; vídeo do WhatsApp dispara um lote direto ao Drive.
 */
export function DriveBackupRuntime() {
  useEffect(() => {
    if (!isNativeAvailable || Platform.OS === 'web') return;
    configureGoogleDrive();

    const boot = () => {
      if (!isDriveConnected()) return;
      void registerDriveSync();
      startAudioPreservation();
      if (readBackupSettings().galleryEnabled) startGalleryWatch();
      void syncNow();
    };
    let bootTimer: ReturnType<typeof setTimeout> | null = null;
    const scheduleBoot = () => {
      if (bootTimer) clearTimeout(bootTimer);
      bootTimer = setTimeout(() => {
        bootTimer = null;
        boot();
      }, BOOT_DELAY_MS);
    };
    scheduleBoot();

    const gallery = addGalleryChangedListener(() => {
      if (!isDriveConnected() || !readBackupSettings().galleryEnabled) return;
      void syncNow(undefined, 6, { focus: 'gallery', galleryLimit: 6 });
    });
    const videos = addWhatsAppVideoReadyListener(() => {
      if (!isDriveConnected()) return;
      if (readBackupSettings().wifiOnly && !isOnWifi()) return;
      void syncNow(undefined, 4, { focus: 'whatsapp-video' });
    });
    const overflow = addMessageOverflowListener(() => {
      if (!isDriveConnected()) return;
      void syncNow();
    });
    const appState = AppState.addEventListener('change', (state) => {
      if (state === 'active') scheduleBoot();
    });

    return () => {
      if (bootTimer) clearTimeout(bootTimer);
      gallery.remove();
      videos.remove();
      overflow.remove();
      appState.remove();
    };
  }, []);

  return null;
}
