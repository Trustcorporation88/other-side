/**
 * Regras puras do backup de vídeo do WhatsApp → Drive (OtherSide/Vídeos).
 * Sem cópia no app: o sync lê o arquivo nas pastas Video do WhatsApp/Business
 * e sobe direto. A UI de vídeo permanece desligada.
 */

/** Pasta única sob OtherSide (irmã de WhatsApp e Galeria). */
export const WHATSAPP_VIDEOS_DRIVE_FOLDER = 'Vídeos';

/**
 * Por sync: evita monopolizar a janela de background com vários MP4 grandes.
 * O restante fica pendente e sobe nas próximas rodadas (AppState / BackgroundTask).
 */
export const MAX_WHATSAPP_VIDEOS_PER_SYNC = 4;

export type DriveUploadDestination = 'gallery-month' | 'whatsapp-month' | 'videos';

export function driveUploadDestination(item: {
  photos: boolean;
  video: boolean;
}): DriveUploadDestination {
  if (item.photos) return 'gallery-month';
  if (item.video) return 'videos';
  return 'whatsapp-month';
}

/**
 * Mesma trava de rede da galeria (`backupSettings.wifiOnly`):
 * com Wi-Fi-only ligado, vídeo do WhatsApp espera rede Wi-Fi.
 */
export function whatsappVideoUploadAllowed(wifiOnly: boolean, onWifi: boolean): boolean {
  return !(wifiOnly && !onWifi);
}

/** Limita quantos vídeos entram num sync; o resto retoma depois. */
export function selectWhatsAppVideosForSync<T>(videos: readonly T[], maxPerSync: number): T[] {
  if (maxPerSync <= 0) return [];
  return videos.slice(0, maxPerSync);
}
