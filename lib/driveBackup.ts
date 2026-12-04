import { File, Paths } from 'expo-file-system';

import {
  deleteGalleryItems,
  getAllWhatsAppMedia,
  clearMessageOverflow,
  getCapturedNotifications,
  getGalleryBackupItems,
  getMessageOverflow,
  getPreservedAudios,
  hasGalleryAccess,
  isCharging,
  isOnWifi,
  restoreCapturedNotifications,
} from '@otherside/notification-capture';

import { categoryOfKind, summarizeAudit, type AuditCategory, type CategoryAudit } from './backupAudit';
import { readBackupSettings } from './backupSettings';
import { materializeRecentDocuments } from './recentDocuments';
import {
  connectedAccountKey,
  downloadDriveText,
  ensureFolder,
  ensureSubFolder,
  getAccessToken,
  listAppFiles,
  moveFileToFolder,
  uploadLocalFile,
  uploadMedia,
  type DriveFileInfo,
} from './googleDrive';
import { dateFromName, monthKeyLocal, monthKeyOf } from './mediaDate';
import {
  childCounts,
  chooseFullestFolder,
  driveIdCandidates,
  duplicateMonthFolderLosers,
  findExistingUpload,
  findMessagesFile,
  indexByNameAndSize,
  isCompleteDownload,
  isMonthFolderName,
  ledgerKey,
  localCopiesSafeToEvict,
  messageRestoreAction,
  messagesNeedUpdate,
  remoteHistoryIncorporated,
  scopeLedgerToAccount,
  shouldMoveIntoMonthFolder,
  type RemoteFile,
} from './uploadIdentity';
import { mergeMessagesForDriveUpload } from './messageBackupSnapshot';
import {
  driveUploadDestination,
  MAX_WHATSAPP_VIDEOS_PER_SYNC,
  WHATSAPP_VIDEOS_DRIVE_FOLDER,
  whatsappVideoUploadAllowed,
} from './videoDriveUpload';

export { MAX_WHATSAPP_VIDEOS_PER_SYNC, WHATSAPP_VIDEOS_DRIVE_FOLDER } from './videoDriveUpload';

// Registro local do que já subiu: id do item -> id do arquivo no Drive.
// Também guarda chaves `ns:nome:tamanho`, estáveis quando o arquivo é regravado.
const RECORD_NAME = 'drive-uploads.json';
// Conta Google dona do registro acima. Outra conta conectada: o registro recomeça vazio.
const RECORD_OWNER_NAME = 'drive-uploads-account.txt';
const LOCK_NAME = 'drive-sync.lock';
// Mesmo valor da appProperty "otherside" do mensagens.json, para reconciliar certo.
const MESSAGES_KEY = 'mensagens';
// Pastas de topo separadas no Drive: WhatsApp e galeria da câmera nunca se misturam.
//   OtherSide/WhatsApp/AAAA-MM   e   OtherSide/Galeria/AAAA-MM
// Vídeos do WhatsApp sobem diretos (sem cópia no app) para OtherSide/Vídeos.
const WHATSAPP_FOLDER = 'WhatsApp';
const GALLERY_FOLDER = 'Galeria';
// Quantas fotos recentes da câmera ficam no celular quando o usuário liga "liberar espaço".
const KEEP_RECENT_PHOTOS = 100;
// Uma cópia grande (vídeo) pode levar vários minutos. O cadeado é renovado a cada arquivo.
const LOCK_TTL_MS = 45 * 60 * 1000;
// No sync automático, a galeria entra aos poucos. O backfill inicial não usa este teto.
const DEFAULT_GALLERY_LIMIT = 24;

const FILE_MIME: Record<string, string> = {
  opus: 'audio/ogg',
  oga: 'audio/ogg',
  ogg: 'audio/ogg',
  m4a: 'audio/mp4',
  aac: 'audio/aac',
  mp3: 'audio/mpeg',
  amr: 'audio/amr',
  wav: 'audio/wav',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  png: 'image/png',
  webp: 'image/webp',
  gif: 'image/gif',
  bmp: 'image/bmp',
  heic: 'image/heic',
  heif: 'image/heif',
  mp4: 'video/mp4',
  m4v: 'video/mp4',
  mov: 'video/quicktime',
  mkv: 'video/x-matroska',
  webm: 'video/webm',
  '3gp': 'video/3gpp',
};

function mimeForFile(fileName: string, explicit?: string): string {
  if (explicit && explicit !== 'application/octet-stream') return explicit;
  const ext = fileName.split('.').pop()?.toLowerCase() ?? '';
  return FILE_MIME[ext] ?? 'application/octet-stream';
}

function recordFile(): File {
  return new File(Paths.document, RECORD_NAME);
}

export function readUploadRecord(): Record<string, string> {
  return readRecord();
}

function readStoredRecord(): Record<string, string> {
  try {
    const file = recordFile();
    if (!file.exists) return {};
    const raw = file.textSync();
    return raw ? (JSON.parse(raw) as Record<string, string>) : {};
  } catch (_error) {
    return {};
  }
}

function recordOwnerFile(): File {
  return new File(Paths.document, RECORD_OWNER_NAME);
}

function readRecordOwner(): string | null {
  try {
    const file = recordOwnerFile();
    if (!file.exists) return null;
    return file.textSync().trim() || null;
  } catch (_error) {
    return null;
  }
}

function writeRecordOwner(owner: string): void {
  try {
    const file = recordOwnerFile();
    if (!file.exists) file.create();
    file.write(owner);
  } catch (_error) {
    // best effort: sem o dono gravado, a próxima leitura confere de novo
  }
}

let recordScopedTo: string | null = null;

/**
 * Registro do que já subiu, sempre da conta Google conectada agora.
 * Ids de arquivos de outra conta não servem para baixar nem provam que algo está no Drive.
 */
function readRecord(): Record<string, string> {
  const stored = readStoredRecord();
  const account = connectedAccountKey();
  if (!account || account === recordScopedTo) return stored;
  const owner = readRecordOwner();
  const scoped = scopeLedgerToAccount(stored, owner, account);
  if (scoped.reset) {
    // Primeiro o registro, depois o dono: se a gravação falhar, a próxima leitura zera de novo.
    writeRecord(scoped.record);
    if (Object.keys(readStoredRecord()).length > 0) return scoped.record;
  }
  if (scoped.owner && scoped.owner !== owner) writeRecordOwner(scoped.owner);
  recordScopedTo = account;
  return scoped.record;
}

function writeRecord(record: Record<string, string>): void {
  try {
    const file = recordFile();
    if (!file.exists) file.create();
    file.write(JSON.stringify(record));
  } catch (_error) {
    // best effort
  }
}

function lockFile(): File {
  return new File(Paths.document, LOCK_NAME);
}

function acquireLock(): boolean {
  try {
    const file = lockFile();
    if (file.exists) {
      const started = Number(file.textSync());
      if (Number.isFinite(started) && Date.now() - started < LOCK_TTL_MS) return false;
    }
    if (!file.exists) file.create();
    file.write(String(Date.now()));
    return true;
  } catch (_error) {
    return true;
  }
}

function touchLock(): void {
  try {
    const file = lockFile();
    if (!file.exists) file.create();
    file.write(String(Date.now()));
  } catch (_error) {
    // best effort
  }
}

function releaseLock(): void {
  try {
    const file = lockFile();
    if (file.exists) file.delete();
  } catch (_error) {
    // best effort
  }
}

export type GallerySkipReason = 'wifi' | 'charging' | 'permission' | 'disabled' | null;

export type SyncResult = {
  uploaded: number;
  failed: number;
  pending: number;
  messagesSynced: boolean;
  gallerySkipped: GallerySkipReason;
};

export type SyncOptions = {
  /** No automático, limita a galeria. O backfill inicial passa um número bem alto. */
  galleryLimit?: number;
  /** 'gallery' sobe fotos antes do restante; 'whatsapp-video' manda o vídeo do WhatsApp na frente. */
  focus?: 'default' | 'gallery' | 'whatsapp-video';
};

type UploadItem = {
  id: string;
  uri: string;
  fileName: string;
  originalModifiedAt: number;
  sizeBytes: number;
  mimeType?: string;
  monthKey: string;
  photos: boolean;
  /** Vídeo do WhatsApp: sobe direto, sem cópia no app. Espera Wi-Fi se a trava da galeria estiver ligada. */
  video: boolean;
  category: AuditCategory;
};

let syncing = false;
let lastPending = 0;

function toRemote(file: DriveFileInfo): RemoteFile {
  return {
    id: file.id,
    name: file.name,
    appId: file.appId,
    parents: file.parents,
    isFolder: file.isFolder,
    size: file.size,
    md5: file.md5,
    createdTime: file.createdTime,
  };
}

function rememberUpload(record: Record<string, string>, item: UploadItem, driveId: string): void {
  record[item.id] = driveId;
  if (item.sizeBytes > 0) record[ledgerKey(item.fileName, item.sizeBytes)] = driveId;
}

export async function syncNow(
  onProgress?: (done: number, total: number) => void,
  maxUploads?: number,
  options?: SyncOptions,
): Promise<SyncResult> {
  const empty: SyncResult = {
    uploaded: 0,
    failed: 0,
    pending: lastPending,
    messagesSynced: false,
    gallerySkipped: null,
  };
  if (syncing || !acquireLock()) return empty;
  syncing = true;
  try {
    const token = await getAccessToken();
    if (!token) return empty;

    const listed = await listAppFiles(token);
    const driveFiles = listed.files.map(toRemote);
    const counts = childCounts(driveFiles);
    const roots = driveFiles.filter(
      (file) => file.isFolder && file.name === 'OtherSide',
    );
    let folderId = chooseFullestFolder(roots, counts)?.id ?? null;
    if (!folderId) {
      if (!listed.complete) return empty;
      folderId = await ensureFolder(token);
    }
    if (!folderId) return empty;

    const record = readRecord();
    const recordAccount = connectedAccountKey();
    // Se a conta Google mudar no meio da rodada, o registro desta conta não é gravado por cima.
    const saveRecord = () => {
      if (connectedAccountKey() === recordAccount) writeRecord(record);
    };
    const byNameSize = indexByNameAndSize(driveFiles);
    const byId = new Set(driveFiles.map((file) => file.id));

    const rootFolderId: string = folderId;
    const driveToken: string = token;

    // Acha (sem criar) uma subpasta de nome fixo dentro de outra, já na listagem do Drive.
    function pickChildFolder(parentId: string, name: string): string | null {
      const candidates = driveFiles.filter(
        (file) => file.isFolder && file.name === name && file.parents.includes(parentId),
      );
      return chooseFullestFolder(candidates, counts)?.id ?? null;
    }

    let whatsappBaseId = pickChildFolder(rootFolderId, WHATSAPP_FOLDER);
    let galleryBaseId = pickChildFolder(rootFolderId, GALLERY_FOLDER);
    let videosBaseId = pickChildFolder(rootFolderId, WHATSAPP_VIDEOS_DRIVE_FOLDER);

    async function ensureWhatsappBase(): Promise<string | null> {
      if (whatsappBaseId) return whatsappBaseId;
      const created = await ensureSubFolder(driveToken, rootFolderId, WHATSAPP_FOLDER);
      if (created) whatsappBaseId = created;
      return whatsappBaseId;
    }
    async function ensureGalleryBase(): Promise<string | null> {
      if (galleryBaseId) return galleryBaseId;
      const created = await ensureSubFolder(driveToken, rootFolderId, GALLERY_FOLDER);
      if (created) galleryBaseId = created;
      return galleryBaseId;
    }
    async function ensureVideosBase(): Promise<string | null> {
      if (videosBaseId) return videosBaseId;
      const created = await ensureSubFolder(driveToken, rootFolderId, WHATSAPP_VIDEOS_DRIVE_FOLDER);
      if (created) videosBaseId = created;
      return videosBaseId;
    }

    // Pastas de mês (AAAA-MM) já existentes dentro de uma base. Nomes repetidos: fica a mais cheia.
    function collectMonthFolders(baseId: string | null): {
      folders: Record<string, string>;
      ids: Set<string>;
    } {
      const folders: Record<string, string> = {};
      const ids = new Set<string>();
      if (!baseId) return { folders, ids };
      const byName = new Map<string, RemoteFile[]>();
      for (const file of driveFiles) {
        if (file.isFolder && isMonthFolderName(file.name) && file.parents.includes(baseId)) {
          const list = byName.get(file.name) ?? [];
          list.push(file);
          byName.set(file.name, list);
        }
      }
      for (const [name, candidates] of byName) {
        const chosen = chooseFullestFolder(candidates, counts);
        if (!chosen) continue;
        folders[name] = chosen.id;
        for (const candidate of candidates) ids.add(candidate.id);
      }
      return { folders, ids };
    }

    const monthFolders: Record<string, string> = {};
    const monthFolderIds = new Set<string>();
    const galleryFolders: Record<string, string> = {};
    const galleryFolderIds = new Set<string>();

    async function monthFolderForKey(key: string): Promise<string | null> {
      const cached = monthFolders[key];
      if (cached) return cached;
      const base = await ensureWhatsappBase();
      if (!base) return null;
      const created = await ensureSubFolder(driveToken, base, key);
      if (created) {
        monthFolders[key] = created;
        monthFolderIds.add(created);
      }
      return created;
    }

    async function galleryFolderForKey(key: string): Promise<string | null> {
      const cached = galleryFolders[key];
      if (cached) return cached;
      const base = await ensureGalleryBase();
      if (!base) return null;
      const created = await ensureSubFolder(driveToken, base, key);
      if (created) {
        galleryFolders[key] = created;
        galleryFolderIds.add(created);
      }
      return created;
    }

    // Reconcilia o registro e leva para o mês só o que ainda está na raiz.
    // Cópias repetidas que já existem no Drive ficam lá: não apagamos nada sozinhos.
    const seen = new Set<string>();
    const migrateCap = maxUploads ? 20 : 2000;
    let migrated = 0;
    let recordChanged = false;

    // Migra a estrutura antiga: pastas de mês soltas na raiz do OtherSide passam para
    // dentro de OtherSide/WhatsApp. Mover a pasta inteira leva todo o conteúdo junto (1 chamada).
    const legacyMonthFolders = driveFiles.filter(
      (file) =>
        file.isFolder && isMonthFolderName(file.name) && file.parents.includes(rootFolderId),
    );
    if (legacyMonthFolders.length > 0) {
      const base = await ensureWhatsappBase();
      if (base && base !== rootFolderId) {
        const folderCap = maxUploads ? 4 : 2000;
        let moved = 0;
        for (const folder of legacyMonthFolders) {
          if (moved >= folderCap) break;
          touchLock();
          if (await moveFileToFolder(driveToken, folder.id, base, rootFolderId)) {
            moved += 1;
            folder.parents = folder.parents.filter((parent) => parent !== rootFolderId);
            if (!folder.parents.includes(base)) folder.parents.push(base);
            monthFolderIds.add(folder.id);
          }
        }
      }
    }

    // Recalcula depois da migração: duas pastas 2026-10 não podem ficar uma congelada
    // e a outra recebendo arquivo novo. Fica a que já tem mais conteúdo.
    function replaceFolderMap(
      target: Record<string, string>,
      ids: Set<string>,
      next: { folders: Record<string, string>; ids: Set<string> },
    ): void {
      Object.keys(target).forEach((key) => delete target[key]);
      Object.assign(target, next.folders);
      for (const id of next.ids) ids.add(id);
    }
    replaceFolderMap(monthFolders, monthFolderIds, collectMonthFolders(whatsappBaseId));
    replaceFolderMap(galleryFolders, galleryFolderIds, collectMonthFolders(galleryBaseId));

    async function consolidateDuplicateMonthFolders(
      baseId: string | null,
      chosen: Record<string, string>,
    ): Promise<void> {
      if (!baseId) return;
      const losers = duplicateMonthFolderLosers(driveFiles, baseId, chosen);
      if (losers.size === 0) return;
      const cap = maxUploads ? 20 : 500;
      let moved = 0;
      for (const file of driveFiles) {
        if (moved >= cap) break;
        if (file.isFolder) continue;
        const from = file.parents.find((parent) => losers.has(parent));
        if (!from) continue;
        const targetId = losers.get(from);
        if (!targetId || file.parents.includes(targetId)) continue;
        touchLock();
        if (await moveFileToFolder(driveToken, file.id, targetId, from)) {
          file.parents = file.parents.filter((parent) => parent !== from);
          if (!file.parents.includes(targetId)) file.parents.push(targetId);
          counts.set(from, Math.max(0, (counts.get(from) ?? 1) - 1));
          counts.set(targetId, (counts.get(targetId) ?? 0) + 1);
          moved += 1;
        }
      }
    }

    await consolidateDuplicateMonthFolders(whatsappBaseId, monthFolders);
    await consolidateDuplicateMonthFolders(galleryBaseId, galleryFolders);

    for (const file of driveFiles) {
      if (file.isFolder) continue;
      if (file.size != null && file.size > 0 && !record[ledgerKey(file.name, file.size)]) {
        record[ledgerKey(file.name, file.size)] = file.id;
        recordChanged = true;
      }
      if (!file.appId) continue;
      if (!seen.has(file.appId)) {
        seen.add(file.appId);
        if (record[file.appId] !== file.id) {
          record[file.appId] = file.id;
          recordChanged = true;
        }
      }

      if (migrated >= migrateCap) continue;
      if (!shouldMoveIntoMonthFolder(file, rootFolderId, monthFolderIds, galleryFolderIds)) continue;
      const date = dateFromName(file.name);
      if (!date) continue;
      const targetId = await monthFolderForKey(monthKeyOf(date));
      if (!targetId) continue;
      if (await moveFileToFolder(token, file.id, targetId, rootFolderId, date.toISOString())) {
        migrated += 1;
        file.parents = file.parents.filter((parent) => parent !== rootFolderId);
        if (!file.parents.includes(targetId)) file.parents.push(targetId);
      }
    }
    for (const local of getPreservedAudios()) {
      if (!local.fileName || local.sizeBytes <= 0) continue;
      const existing = findExistingUpload(byNameSize, local.fileName, local.sizeBytes);
      if (!existing) continue;
      if (record[local.id] !== existing.id) {
        record[local.id] = existing.id;
        recordChanged = true;
      }
      const key = ledgerKey(local.fileName, local.sizeBytes);
      if (record[key] !== existing.id) {
        record[key] = existing.id;
        recordChanged = true;
      }
    }
    if (recordChanged) saveRecord();

    const mediaItems = await collectMediaItems();
    const gallery = await collectGalleryItems();
    const gallerySkipped = gallery.skipped;
    // Vídeos: só Drive (OtherSide/Vídeos), sem cartão/cópia no app. Depois do restante leve.
    const videos = mediaItems.filter((item) => item.video);
    const otherMedia = mediaItems.filter((item) => !item.video);
    const ordered =
      options?.focus === 'gallery'
        ? [...gallery.items, ...otherMedia, ...videos]
        : options?.focus === 'whatsapp-video'
          ? [...videos, ...otherMedia, ...gallery.items]
          : [...otherMedia, ...videos, ...gallery.items];
    const galleryLimit = options?.galleryLimit ?? (maxUploads ? maxUploads : DEFAULT_GALLERY_LIMIT);

    let uploaded = 0;
    let failed = 0;
    const pendingItems = ordered.filter((item) => !isAlreadyUploaded(record, byNameSize, byId, item, listed.complete));
    const settings = readBackupSettings();
    const allowWhatsAppVideos = whatsappVideoUploadAllowed(settings.wifiOnly, isOnWifi());
    let galleryKept = 0;
    let videosKept = 0;
    const work = pendingItems.filter((item) => {
      if (item.photos) {
        if (gallerySkipped) return false;
        if (galleryKept >= galleryLimit) return false;
        galleryKept += 1;
        return true;
      }
      if (item.video) {
        if (!allowWhatsAppVideos) return false;
        if (videosKept >= MAX_WHATSAPP_VIDEOS_PER_SYNC) return false;
        videosKept += 1;
        return true;
      }
      return true;
    });

    for (const item of work) {
      touchLock();
      const destination = driveUploadDestination(item);
      const targetId =
        destination === 'gallery-month'
          ? await galleryFolderForKey(item.monthKey)
          : destination === 'videos'
            ? await ensureVideosBase()
            : await monthFolderForKey(item.monthKey);
      const existing = findExistingUpload(byNameSize, item.fileName, item.sizeBytes, targetId ?? undefined);
      if (existing) {
        rememberUpload(record, item, existing.id);
        saveRecord();
        continue;
      }

      const date = item.photos
        ? new Date(item.originalModifiedAt || Date.now())
        : (dateFromName(item.fileName) ?? new Date(item.originalModifiedAt || Date.now()));
      const modifiedTime = new Date(item.originalModifiedAt || date.getTime()).toISOString();
      const driveId = await uploadLocalFile(token, {
        fileUri: item.uri,
        name: item.fileName,
        mimeType: mimeForFile(item.fileName, item.mimeType),
        folderId: targetId ?? folderId,
        appId: item.id,
        modifiedTime,
        // MP4 grandes: sessão resumable do Drive (falha → próxima rodada tenta de novo).
        resumable: item.video,
      });
      if (driveId) {
        rememberUpload(record, item, driveId);
        const stored: RemoteFile = {
          id: driveId,
          name: item.fileName,
          appId: item.id,
          parents: [targetId ?? folderId],
          isFolder: false,
          size: item.sizeBytes,
          md5: null,
          createdTime: null,
        };
        const key = ledgerKey(item.fileName, item.sizeBytes);
        const list = byNameSize.get(key);
        if (list) list.push(stored);
        else if (item.sizeBytes > 0) byNameSize.set(key, [stored]);
        byId.add(driveId);
        uploaded += 1;
        saveRecord();
        onProgress?.(uploaded, work.length);
        if (maxUploads && uploaded >= maxUploads) break;
      } else {
        failed += 1;
      }
    }

    const remoteIncorporated = await incorporateRemoteMessages(token, folderId, record, driveFiles);
    const messagesSynced = await syncMessages(token, folderId, record, driveFiles, remoteIncorporated);
    saveRecord();
    // Só a listagem que veio do Drive confirma: o que subiu agora espera a próxima rodada.
    if (connectedAccountKey() === recordAccount) evictOldLocalFiles(record, indexByNameAndSize(driveFiles));
    await offloadCameraPhotos(byNameSize, galleryFolderIds, listed.complete);
    try {
      await materializeRecentDocuments({ token, remote: driveFiles, record });
    } catch (_error) {
      // A aba Documentos tenta de novo ao abrir.
    }

    const stillPending = ordered.filter(
      (item) => !isAlreadyUploaded(record, byNameSize, byId, item, listed.complete),
    ).length;
    lastPending = stillPending;
    return { uploaded, failed, pending: stillPending, messagesSynced, gallerySkipped };
  } catch (_error) {
    return empty;
  } finally {
    syncing = false;
    releaseLock();
  }
}

function isAlreadyUploaded(
  record: Record<string, string>,
  byNameSize: Map<string, RemoteFile[]>,
  byId: Set<string>,
  item: UploadItem,
  listComplete: boolean,
): boolean {
  const onDrive = findExistingUpload(byNameSize, item.fileName, item.sizeBytes);
  if (onDrive) return true;
  const known = record[ledgerKey(item.fileName, item.sizeBytes)] || record[item.id];
  if (!known) return false;
  if (!listComplete) return true;
  return byId.has(known);
}

async function collectMediaItems(): Promise<UploadItem[]> {
  const uploadMap = new Map<string, UploadItem>();
  const add = (item: {
    id: string;
    uri: string;
    fileName: string;
    originalModifiedAt: number;
    sizeBytes: number;
    kind?: string;
  }) => {
    if (!item.fileName || item.sizeBytes <= 0) return;
    const stableId = ledgerKey(item.fileName, item.sizeBytes);
    if (uploadMap.has(stableId)) return;
    const date = dateFromName(item.fileName) ?? new Date(item.originalModifiedAt || Date.now());
    uploadMap.set(stableId, {
      id: item.id,
      uri: item.uri,
      fileName: item.fileName,
      originalModifiedAt: item.originalModifiedAt,
      sizeBytes: item.sizeBytes,
      monthKey: monthKeyOf(date),
      photos: false,
      video: item.kind === 'video',
      category: categoryOfKind(item.kind),
    });
  };
  for (const media of await getAllWhatsAppMedia()) add(media);
  for (const local of getPreservedAudios()) add(local);
  return [...uploadMap.values()];
}

async function collectGalleryItems(): Promise<{ items: UploadItem[]; skipped: GallerySkipReason }> {
  const settings = readBackupSettings();
  if (!settings.galleryEnabled) return { items: [], skipped: 'disabled' };
  if (!hasGalleryAccess()) return { items: [], skipped: 'permission' };

  let skipped: GallerySkipReason = null;
  if (settings.wifiOnly && !isOnWifi()) skipped = 'wifi';
  else if (settings.requireCharging && !isCharging()) skipped = 'charging';

  let listed: Awaited<ReturnType<typeof getGalleryBackupItems>> = [];
  try {
    listed = await getGalleryBackupItems(settings.includeWhatsAppImages);
  } catch (_error) {
    return { items: [], skipped: skipped ?? 'permission' };
  }

  const items: UploadItem[] = [];
  const seen = new Set<string>();
  for (const photo of listed) {
    const sizeBytes = Number(photo.sizeBytes);
    const fileName = photo.fileName?.trim();
    if (!fileName || !Number.isFinite(sizeBytes) || sizeBytes <= 0 || !photo.uri) continue;
    const key = ledgerKey(fileName, sizeBytes);
    if (seen.has(key)) continue;
    seen.add(key);
    const takenAt = Number(photo.takenAt) || Date.now();
    items.push({
      id: photo.id || key,
      uri: photo.uri,
      fileName,
      originalModifiedAt: takenAt,
      sizeBytes,
      mimeType: photo.mimeType,
      monthKey: monthKeyLocal(takenAt),
      photos: true,
      video: false,
      category: 'gallery',
    });
  }
  return { items, skipped };
}

/** Sobe o backfill da galeria sem o teto do sync automático. */
export async function backfillGallery(
  onProgress?: (done: number, total: number) => void,
): Promise<SyncResult> {
  return syncNow(onProgress, undefined, { galleryLimit: Number.MAX_SAFE_INTEGER, focus: 'gallery' });
}

/** Tudo o que falta, sem o teto da galeria do sync automático. WhatsApp vai na frente. */
export async function syncEverything(
  onProgress?: (done: number, total: number) => void,
): Promise<SyncResult> {
  return syncNow(onProgress, undefined, { galleryLimit: Number.MAX_SAFE_INTEGER });
}

export type BackupAudit = {
  checkedAt: number;
  /** Falso quando a listagem do Drive veio incompleta: "no Drive" confia no registro local. */
  driveListComplete: boolean;
  categories: CategoryAudit[];
  gallery: 'ok' | 'disabled' | 'permission';
  messages: { local: number; onDrive: boolean; upToDate: boolean };
  /** Vídeos do WhatsApp que esperam Wi-Fi para subir. */
  waitingWifi: boolean;
};

/**
 * Confere, arquivo por arquivo, o que existe no aparelho contra o que já está no Drive
 * (mesmo nome e tamanho). Só lê: não envia nem apaga nada.
 */
export async function auditBackup(): Promise<BackupAudit | null> {
  const token = await getAccessToken();
  if (!token) return null;

  const listed = await listAppFiles(token);
  const driveFiles = listed.files.map(toRemote);
  const record = readRecord();
  const byNameSize = indexByNameAndSize(driveFiles);
  const byId = new Set(driveFiles.map((file) => file.id));

  const mediaItems = await collectMediaItems();
  const gallery = await collectGalleryItems();
  const entries = [...mediaItems, ...gallery.items].map((item) => ({
    category: item.category,
    monthKey: item.monthKey,
    onDrive: isAlreadyUploaded(record, byNameSize, byId, item, listed.complete),
  }));

  const roots = driveFiles.filter((file) => file.isFolder && file.name === 'OtherSide');
  const rootId = chooseFullestFolder(roots, childCounts(driveFiles))?.id ?? '';
  const remoteMessages = findMessagesFile(driveFiles, rootId, record[MESSAGES_KEY]);
  const snapshot = writeMessagesSnapshot();
  const settings = readBackupSettings();

  return {
    checkedAt: Date.now(),
    driveListComplete: listed.complete,
    categories: summarizeAudit(entries),
    gallery:
      gallery.skipped === 'disabled' ? 'disabled' : gallery.skipped === 'permission' ? 'permission' : 'ok',
    messages: {
      local: getCapturedNotifications().length,
      onDrive: Boolean(remoteMessages),
      upToDate: Boolean(
        remoteMessages && snapshot && !messagesNeedUpdate({ size: snapshot.size, md5: snapshot.md5 }, remoteMessages),
      ),
    },
    waitingWifi: settings.wifiOnly && !isOnWifi(),
  };
}

function writeMessagesSnapshot(): File | null {
  const notifications = mergeMessagesForDriveUpload(
    getCapturedNotifications(),
    getMessageOverflow(),
  );
  if (notifications.length === 0) return null;
  const tmp = new File(Paths.cache, 'otherside-mensagens.json');
  if (tmp.exists) tmp.delete();
  tmp.create();
  tmp.write(JSON.stringify(notifications, null, 2));
  return tmp;
}

/**
 * Baixa o mensagens.json e junta com o histórico local.
 * Sem arquivo, ou se ele já é igual ao aparelho, não baixa.
 * Falha de rede não mexe no histórico e impede regravar o Drive nesta tentativa.
 */
async function incorporateRemoteMessages(
  token: string,
  folderId: string,
  record: Record<string, string>,
  driveFiles: RemoteFile[],
): Promise<boolean> {
  try {
    const remote = findMessagesFile(driveFiles, folderId, record[MESSAGES_KEY]);
    if (remote) record[MESSAGES_KEY] = remote.id;
    const localFile = writeMessagesSnapshot();
    const action = messageRestoreAction(
      remote,
      localFile ? { size: localFile.size, md5: localFile.md5 } : null,
    );
    if (action !== 'download' || !remote) return remoteHistoryIncorporated(action, 'unchanged');

    const downloaded = await downloadDriveText(token, remote.id);
    if (!downloaded || !isCompleteDownload(downloaded.byteLength, remote.size)) {
      return remoteHistoryIncorporated('download', 'failed');
    }
    return remoteHistoryIncorporated('download', restoreCapturedNotifications(downloaded.text));
  } catch (_error) {
    return false;
  }
}

/** Sobe (ou atualiza) um único JSON com o texto das mensagens preservadas. */
async function syncMessages(
  token: string,
  folderId: string,
  record: Record<string, string>,
  driveFiles: RemoteFile[],
  remoteIncorporated: boolean,
): Promise<boolean> {
  try {
    const overflowIds = getMessageOverflow().map((item) => item.id);
    const tmp = writeMessagesSnapshot();
    if (!tmp) return false;
    const local = { size: tmp.size, md5: tmp.md5 };
    const remote = findMessagesFile(driveFiles, folderId, record[MESSAGES_KEY]);

    if (remote) {
      record[MESSAGES_KEY] = remote.id;
      if (!messagesNeedUpdate(local, remote)) return true;
      // Sem incorporar o arquivo remoto, não substitui o backup por um histórico mais curto.
      if (!remoteIncorporated) return false;
      const ok = await uploadMedia(token, remote.id, tmp.uri, 'application/json');
      if (ok && overflowIds.length > 0) clearMessageOverflow(overflowIds);
      // Falha transitória não cria outro mensagens.json.
      return ok;
    }
    if (!remoteIncorporated) return false;

    const driveId = await uploadLocalFile(token, {
      fileUri: tmp.uri,
      name: 'mensagens.json',
      mimeType: 'application/json',
      folderId,
      appId: 'mensagens',
    });
    if (driveId) {
      record[MESSAGES_KEY] = driveId;
      if (overflowIds.length > 0) clearMessageOverflow(overflowIds);
      return true;
    }
    return false;
  } catch (_error) {
    return false;
  }
}

/** Id do arquivo no Drive para um item preservado, ou null se ainda não subiu. */
export function driveFileIdFor(id: string, fileName?: string, sizeBytes?: number): string | null {
  return driveIdCandidatesFor(id, fileName, sizeBytes)[0] ?? null;
}

export function driveIdCandidatesFor(id: string, fileName?: string, sizeBytes?: number): string[] {
  return driveIdCandidates(readRecord(), id, fileName ?? '', sizeBytes ?? 0);
}

/**
 * Apaga a cópia local (arquivo cheio) das fotos e documentos antigos, mantendo índice e
 * miniatura. Só sai a cópia que aparece na listagem do Drive desta sincronização, com o mesmo
 * nome, tamanho e id do registro — o registro sozinho não prova que o arquivo continua lá.
 * Áudio fica sempre no aparelho: é pequeno e precisa tocar sem rede.
 */
function evictOldLocalFiles(
  record: Record<string, string>,
  listedByNameSize: ReadonlyMap<string, readonly RemoteFile[]>,
): void {
  for (const item of localCopiesSafeToEvict(getPreservedAudios(), record, listedByNameSize, Date.now())) {
    try {
      const local = new File(item.uri);
      if (local.exists) local.delete();
    } catch (_error) {
      // best effort
    }
  }
}

/**
 * Libera espaço: mantém só as fotos mais recentes da câmera no celular e apaga as mais antigas
 * que JÁ estão confirmadas no Drive. Regras de segurança (nada some do aparelho por acidente):
 *  - precisa estar ligado de propósito nos Ajustes (desligado por padrão);
 *  - só fotos da câmera (source "camera"); vídeo da câmera não entra aqui
 *    (vídeos do WhatsApp sobem para OtherSide/Vídeos sem apagar o original);
 *  - mantém as KEEP_RECENT_PHOTOS mais recentes, sempre;
 *  - só apaga o que aparece na listagem atual do Drive, dentro de uma pasta Galeria/AAAA-MM,
 *    com o mesmo nome e tamanho — nunca só pelo registro local.
 */
async function offloadCameraPhotos(
  byNameSize: Map<string, RemoteFile[]>,
  galleryFolderIds: ReadonlySet<string>,
  listComplete: boolean,
): Promise<void> {
  if (!listComplete) return;
  const settings = readBackupSettings();
  if (!settings.offloadCameraEnabled) return;
  if (!hasGalleryAccess()) return;

  let listed: Awaited<ReturnType<typeof getGalleryBackupItems>>;
  try {
    listed = await getGalleryBackupItems(false);
  } catch (_error) {
    return;
  }

  const photos = listed
    .filter(
      (photo) =>
        photo.source === 'camera' &&
        typeof photo.uri === 'string' &&
        photo.uri.length > 0 &&
        (photo.mimeType ?? '').toLowerCase().startsWith('image/') &&
        Number(photo.sizeBytes) > 0 &&
        Boolean(photo.fileName),
    )
    .sort((left, right) => (Number(right.takenAt) || 0) - (Number(left.takenAt) || 0));
  if (photos.length <= KEEP_RECENT_PHOTOS) return;

  const toDelete: string[] = [];
  for (const photo of photos.slice(KEEP_RECENT_PHOTOS)) {
    const onDrive = findExistingUpload(byNameSize, photo.fileName, Number(photo.sizeBytes));
    if (!onDrive) continue;
    if (!onDrive.parents.some((parent) => galleryFolderIds.has(parent))) continue;
    toDelete.push(photo.uri);
  }
  if (toDelete.length === 0) return;
  try {
    touchLock();
    await deleteGalleryItems(toDelete);
  } catch (_error) {
    // best effort
  }
}

/** Quantos arquivos ainda faltam subir (do último cálculo de sincronização). */
export function pendingCount(): number {
  return lastPending;
}

/** Quantos arquivos distintos já estão no Drive (sem contar o mensagens.json duas vezes). */
export function uploadedCount(): number {
  const record = readRecord();
  const ids = new Set<string>();
  for (const [key, value] of Object.entries(record)) {
    if (!value || key === MESSAGES_KEY) continue;
    ids.add(value);
  }
  return ids.size;
}
