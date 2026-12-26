import { requireOptionalNativeModule } from 'expo-modules-core';

export type CapturedNotification = {
  id: string;
  conversation: string;
  sender: string;
  message: string;
  receivedAt: number;
  packageName: string;
  isDemo: boolean;
  audioStatus:
    | 'not_applicable'
    | 'not_provided'
    | 'not_accessible'
    | 'accessible'
    | 'saved'
    | 'video_no_permission'
    | 'video_not_downloaded'
    | 'video_not_found'
    | 'document_not_downloaded'
    | 'document_not_found';
  /** A mensagem foi apagada no WhatsApp depois de chegar numa notificação. */
  deleted?: boolean;
  /** Falso quando o WhatsApp só entregou o aviso de mensagem apagada, sem o texto. */
  textPreserved?: boolean;
  /** "video" quando o aviso trouxe um anexo de vídeo. */
  attachmentKind?: string;
  /** Aviso do próprio WhatsApp sobre envio ou download. Fica gravado e some da lista. */
  systemProgress?: boolean;
  /** Vídeo que esta conta enviou. */
  outgoing?: boolean;
  /** Quando o aviso apareceu no aparelho (pode ser bem depois da mensagem). */
  seenAt?: number;
};

export type PreservedAudio = {
  id: string;
  fileName: string;
  localPath: string;
  uri: string;
  thumbUri: string;
  sizeBytes: number;
  sourcePackage: string;
  /** Caminho original no disco (`path|size`), para o ligador JS espelhar accountsCompatible. */
  sourceKey?: string;
  origin: 'received' | 'sent' | 'unknown';
  originalModifiedAt: number;
  preservedAt: number;
  /** Horário real do arquivo no disco. O carimbo do aviso não reescreve este campo. */
  fileModifiedAt?: number;
  kind: 'audio' | 'image' | 'document' | 'video';
  /** Id da mensagem do WhatsApp ligada diretamente pelo código nativo, quando conhecido. */
  messageId?: string;
  /** O arquivo veio dentro do aviso: a ligação é certa. */
  exactLink?: boolean;
  /** Ligada pelo número do WhatsApp: foto baixada muito depois da mensagem. */
  orderLink?: boolean;
};

export type VideoAccessStatus = 'full' | 'partial' | 'none';

export type WhatsAppMediaItem = {
  id: string;
  uri: string;
  fileName: string;
  kind: 'audio' | 'image' | 'document';
  originalModifiedAt: number;
  sizeBytes: number;
};

export type GalleryBackupItem = {
  id: string;
  uri: string;
  fileName: string;
  mimeType: string;
  sizeBytes: number;
  takenAt: number;
  relativePath: string;
  source: 'camera' | 'whatsapp';
};

type NativeEvents = {
  onNotificationCaptured: (event: CapturedNotification) => void;
  onAudioPreserved: (event: PreservedAudio) => void;
  onGalleryChanged: (event: { at: number }) => void;
  onWhatsAppVideoReady: (event: { at: number }) => void;
  onNotificationsRestored: (event: { at: number }) => void;
  onMessageOverflow: (event: { at: number }) => void;
};

type NativeModule = {
  addListener: <EventName extends keyof NativeEvents>(
    eventName: EventName,
    listener: NativeEvents[EventName]
  ) => { remove: () => void };
  isListenerEnabled: () => boolean;
  openNotificationSettings: () => void;
  getCapturedNotifications: () => CapturedNotification[];
  getMessageOverflow: () => CapturedNotification[];
  getMessageOverflowCount: () => number;
  clearMessageOverflow: (ids: string[]) => void;
  deleteCapturedNotification: (id: string) => void;
  clearCapturedNotifications: () => void;
  restoreCapturedNotifications?: (raw: string) => string;
  isAudioPreservationSupported: () => boolean;
  hasAllFilesAccess: () => boolean;
  requestAllFilesAccess: () => void;
  startAudioPreservation: () => void;
  getPreservedAudios: () => PreservedAudio[];
  getAllWhatsAppMedia: () => Promise<WhatsAppMediaItem[]>;
  hasGalleryAccess: () => boolean;
  getVideoAccessStatus?: () => VideoAccessStatus;
  openAppSettings?: () => void;
  isOnWifi: () => boolean;
  isCharging: () => boolean;
  startGalleryWatch: () => void;
  stopGalleryWatch: () => void;
  requestGalleryAccess: () => Promise<{ granted?: boolean } | null>;
  getGalleryBackupItems: (includeWhatsApp: boolean) => Promise<GalleryBackupItem[]>;
  deleteGalleryItems: (uris: string[]) => Promise<number>;
  openContentUri: (uri: string, mimeType: string) => boolean;
  getPreservedAudioUri: (id: string) => string | null;
  getOriginalMediaUri?: (id: string) => string | null;
  deletePreservedAudio: (id: string) => void;
  clearPreservedAudios: () => void;
  buildMediaDiagnosticReport?: (
    appVersion: string,
    versionCode: number
  ) => Promise<MediaDiagnosticReportResult | string>;
  shareMediaDiagnosticFile?: (path: string) => boolean;
};

export type MediaDiagnosticReportResult = {
  path: string;
  uri: string;
  bytes: number;
  sections: number;
  complete: boolean;
  errors: number;
};

const nativeModule = (() => {
  try {
    return requireOptionalNativeModule<NativeModule>('OtherSideNotificationCapture');
  } catch (_error) {
    return null;
  }
})();

export const isNativeAvailable = nativeModule !== null;

export function isListenerEnabled(): boolean {
  try {
    return nativeModule?.isListenerEnabled() ?? false;
  } catch (_error) {
    return false;
  }
}

export function openNotificationSettings(): void {
  try {
    nativeModule?.openNotificationSettings();
  } catch (_error) {
    // A missing native activity must not block the application shell.
  }
}

function asArray<T>(value: T[] | null | undefined): T[] {
  return Array.isArray(value) ? value : [];
}

export function getCapturedNotifications(): CapturedNotification[] {
  try {
    return asArray(nativeModule?.getCapturedNotifications());
  } catch (_error) {
    return [];
  }
}

export function getMessageOverflow(): CapturedNotification[] {
  try {
    return asArray(nativeModule?.getMessageOverflow());
  } catch (_error) {
    return [];
  }
}

export function getMessageOverflowCount(): number {
  try {
    return nativeModule?.getMessageOverflowCount() ?? 0;
  } catch (_error) {
    return 0;
  }
}

export function clearMessageOverflow(ids: string[]): void {
  try {
    nativeModule?.clearMessageOverflow(ids);
  } catch (_error) {
    // Best effort.
  }
}

export function addMessageOverflowListener(listener: () => void) {
  try {
    return (
      nativeModule?.addListener('onMessageOverflow', () => listener()) ?? { remove: () => undefined }
    );
  } catch (_error) {
    return { remove: () => undefined };
  }
}

export function deleteCapturedNotification(id: string): void {
  try {
    nativeModule?.deleteCapturedNotification(id);
  } catch (_error) {
    // Deletion is best effort and never blocks the application shell.
  }
}

export function clearCapturedNotifications(): void {
  try {
    nativeModule?.clearCapturedNotifications();
  } catch (_error) {
    // Clearing is best effort and never blocks the application shell.
  }
}

export type MessageRestoreOutcome = 'restored' | 'unchanged' | 'failed' | 'unsupported';

/** Grava o mensagens.json do Drive no histórico local. Não apaga nada se o texto for inválido. */
export function restoreCapturedNotifications(raw: string): MessageRestoreOutcome {
  try {
    const restore = nativeModule?.restoreCapturedNotifications;
    if (!restore) return 'unsupported';
    const outcome = restore(raw);
    if (outcome === 'restored' || outcome === 'unchanged' || outcome === 'failed') return outcome;
    return 'failed';
  } catch (_error) {
    return 'failed';
  }
}

export function addNotificationsRestoredListener(listener: () => void) {
  try {
    return (
      nativeModule?.addListener('onNotificationsRestored', () => listener()) ?? { remove: () => undefined }
    );
  } catch (_error) {
    return { remove: () => undefined };
  }
}

export function addNotificationListener(
  listener: (notification: CapturedNotification) => void
) {
  try {
    return nativeModule?.addListener('onNotificationCaptured', listener) ?? { remove: () => undefined };
  } catch (_error) {
    return { remove: () => undefined };
  }
}

export function isAudioPreservationSupported(): boolean {
  try {
    return nativeModule?.isAudioPreservationSupported() ?? false;
  } catch (_error) {
    return false;
  }
}

export function hasAllFilesAccess(): boolean {
  try {
    return nativeModule?.hasAllFilesAccess() ?? false;
  } catch (_error) {
    return false;
  }
}

export function requestAllFilesAccess(): void {
  try {
    nativeModule?.requestAllFilesAccess();
  } catch (_error) {
    // Opening the system settings screen is best effort.
  }
}

export function startAudioPreservation(): void {
  try {
    nativeModule?.startAudioPreservation();
  } catch (_error) {
    // Starting the observer is best effort and never blocks the application shell.
  }
}

export function getPreservedAudios(): PreservedAudio[] {
  try {
    return asArray(nativeModule?.getPreservedAudios());
  } catch (_error) {
    return [];
  }
}

/** Percorre as pastas do WhatsApp fora da thread do JS (milhares de arquivos travavam a tela). */
export async function getAllWhatsAppMedia(): Promise<WhatsAppMediaItem[]> {
  try {
    return asArray(await nativeModule?.getAllWhatsAppMedia());
  } catch (_error) {
    return [];
  }
}

export function hasGalleryAccess(): boolean {
  try {
    return nativeModule?.hasGalleryAccess() ?? false;
  } catch (_error) {
    return false;
  }
}

export function getVideoAccessStatus(): VideoAccessStatus {
  try {
    const status = nativeModule?.getVideoAccessStatus?.();
    if (status === 'full' || status === 'partial' || status === 'none') return status;
    return hasAllFilesAccess() || hasGalleryAccess() ? 'full' : 'none';
  } catch (_error) {
    return 'none';
  }
}

export function openAppSettings(): void {
  try {
    nativeModule?.openAppSettings?.();
  } catch (_error) {
    // Opening app settings is best effort.
  }
}

export function isOnWifi(): boolean {
  try {
    return nativeModule?.isOnWifi() ?? false;
  } catch (_error) {
    return false;
  }
}

export function isCharging(): boolean {
  try {
    return nativeModule?.isCharging() ?? false;
  } catch (_error) {
    return false;
  }
}

export function startGalleryWatch(): void {
  try {
    nativeModule?.startGalleryWatch();
  } catch (_error) {
    // Observar a galeria é best effort.
  }
}

export function stopGalleryWatch(): void {
  try {
    nativeModule?.stopGalleryWatch();
  } catch (_error) {
    // Parar o observador é best effort.
  }
}

export async function requestGalleryAccess(): Promise<boolean> {
  try {
    await nativeModule?.requestGalleryAccess();
  } catch (_error) {
    return hasGalleryAccess();
  }
  return hasGalleryAccess();
}

export function openContentUri(uri: string, mimeType: string): boolean {
  try {
    return nativeModule?.openContentUri(uri, mimeType) ?? false;
  } catch (_error) {
    return false;
  }
}

export async function getGalleryBackupItems(includeWhatsApp: boolean): Promise<GalleryBackupItem[]> {
  try {
    return asArray(await nativeModule?.getGalleryBackupItems(includeWhatsApp));
  } catch (_error) {
    return [];
  }
}

/** Apaga do aparelho os itens da galeria pelas URIs content:// informadas. Devolve quantos saíram. */
export async function deleteGalleryItems(uris: string[]): Promise<number> {
  if (uris.length === 0) return 0;
  try {
    return (await nativeModule?.deleteGalleryItems(uris)) ?? 0;
  } catch (_error) {
    return 0;
  }
}

export function addGalleryChangedListener(listener: () => void) {
  try {
    return nativeModule?.addListener('onGalleryChanged', () => listener()) ?? { remove: () => undefined };
  } catch (_error) {
    return { remove: () => undefined };
  }
}

export function addWhatsAppVideoReadyListener(listener: () => void) {
  try {
    return nativeModule?.addListener('onWhatsAppVideoReady', () => listener()) ?? { remove: () => undefined };
  } catch (_error) {
    return { remove: () => undefined };
  }
}

export function getPreservedAudioUri(id: string): string | null {
  try {
    return nativeModule?.getPreservedAudioUri(id) ?? null;
  } catch (_error) {
    return null;
  }
}

/** Arquivo original ainda inteiro na pasta do WhatsApp (precisa do APK novo; antes devolve null). */
export function getOriginalMediaUri(id: string): string | null {
  try {
    return nativeModule?.getOriginalMediaUri?.(id) ?? null;
  } catch (_error) {
    return null;
  }
}

export function deletePreservedAudio(id: string): void {
  try {
    nativeModule?.deletePreservedAudio(id);
  } catch (_error) {
    // Deletion is best effort and never blocks the application shell.
  }
}

export function clearPreservedAudios(): void {
  try {
    nativeModule?.clearPreservedAudios();
  } catch (_error) {
    // Clearing is best effort and never blocks the application shell.
  }
}

export function addAudioPreservedListener(listener: (audio: PreservedAudio) => void) {
  try {
    return nativeModule?.addListener('onAudioPreserved', listener) ?? { remove: () => undefined };
  } catch (_error) {
    return { remove: () => undefined };
  }
}

/** Gera o Diagnóstico em arquivo no cache (não devolve o texto pelo bridge). */
export async function buildMediaDiagnosticReport(
  appVersion: string,
  versionCode: number
): Promise<MediaDiagnosticReportResult | null> {
  try {
    const build = nativeModule?.buildMediaDiagnosticReport;
    if (!build) return null;
    const raw = await build(appVersion, versionCode);
    if (!raw || typeof raw === 'string') return null;
    if (typeof raw.path !== 'string' || !raw.path) return null;
    return {
      path: raw.path,
      uri: typeof raw.uri === 'string' ? raw.uri : `file://${raw.path}`,
      bytes: Number(raw.bytes) || 0,
      sections: Number(raw.sections) || 0,
      complete: Boolean(raw.complete),
      errors: Number(raw.errors) || 0,
    };
  } catch (_error) {
    return null;
  }
}

/** Abre o share sheet com o .txt como anexo (FileProvider), não como EXTRA_TEXT. */
export function shareMediaDiagnosticFile(path: string): boolean {
  try {
    return nativeModule?.shareMediaDiagnosticFile?.(path) ?? false;
  } catch (_error) {
    return false;
  }
}
