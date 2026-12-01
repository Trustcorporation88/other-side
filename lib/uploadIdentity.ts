/** Arquivo já criado pelo app no Drive. Campos usados para não enviar de novo. */
export type RemoteFile = {
  id: string;
  name: string;
  appId?: string;
  parents: string[];
  isFolder: boolean;
  size: number | null;
  md5: string | null;
  createdTime: string | null;
};

export type FolderCandidate = {
  id: string;
  createdTime: string | null;
};

/**
 * Chave estável de um arquivo já enviado: nome + tamanho.
 * A data de modificação fica de fora. O WhatsApp regrava o mesmo
 * áudio (mesmo nome e mesmo tamanho) e o lastModified muda.
 */
export function ledgerKey(name: string, size: number): string {
  return `ns:${name}:${size}`;
}

export function indexByNameAndSize(files: readonly RemoteFile[]): Map<string, RemoteFile[]> {
  const index = new Map<string, RemoteFile[]>();
  for (const file of files) {
    if (file.isFolder || file.size == null || !Number.isFinite(file.size) || file.size <= 0) continue;
    const key = ledgerKey(file.name, file.size);
    const list = index.get(key);
    if (list) list.push(file);
    else index.set(key, [file]);
  }
  return index;
}

/** Procura uma cópia já existente (mesmo nome e tamanho). Prefere a pasta de destino. */
export function findExistingUpload(
  index: ReadonlyMap<string, readonly RemoteFile[]>,
  name: string,
  size: number,
  preferredFolderId?: string,
): RemoteFile | null {
  if (!name || !Number.isFinite(size) || size <= 0) return null;
  const matches = index.get(ledgerKey(name, size));
  if (!matches || matches.length === 0) return null;
  if (preferredFolderId) {
    const preferred = matches.find((file) => file.parents.includes(preferredFolderId));
    if (preferred) return preferred;
  }
  return matches[0] ?? null;
}

/**
 * Entre pastas com o mesmo nome, fica com a que já tem mais arquivos.
 * Empate: a mais antiga, para a escolha não mudar a cada sincronização.
 */
export function chooseFullestFolder(
  candidates: readonly FolderCandidate[],
  childCounts: ReadonlyMap<string, number>,
): FolderCandidate | null {
  if (candidates.length === 0) return null;
  return [...candidates].sort((left, right) => {
    const byCount = (childCounts.get(right.id) ?? 0) - (childCounts.get(left.id) ?? 0);
    if (byCount !== 0) return byCount;
    const leftTime = left.createdTime ?? '';
    const rightTime = right.createdTime ?? '';
    if (leftTime !== rightTime) return leftTime < rightTime ? -1 : 1;
    return left.id < right.id ? -1 : 1;
  })[0];
}

export function childCounts(files: readonly RemoteFile[]): Map<string, number> {
  const counts = new Map<string, number>();
  for (const file of files) {
    for (const parent of file.parents) {
      counts.set(parent, (counts.get(parent) ?? 0) + 1);
    }
  }
  return counts;
}

const MONTH_FOLDER_NAME = /^\d{4}-\d{2}$/;

export function isMonthFolderName(name: string): boolean {
  return MONTH_FOLDER_NAME.test(name);
}

/**
 * Pastas AAAA-MM repetidas na mesma base: as que perderam para a mais cheia.
 * O app move o conteúdo para a vencedora; as pastas vazias ficam (não apagamos nada no Drive).
 */
export function duplicateMonthFolderLosers(
  files: readonly RemoteFile[],
  parentId: string,
  chosen: Readonly<Record<string, string>>,
): Map<string, string> {
  const losers = new Map<string, string>();
  if (!parentId) return losers;
  for (const file of files) {
    if (!file.isFolder || !isMonthFolderName(file.name) || !file.parents.includes(parentId)) continue;
    const winner = chosen[file.name];
    if (winner && file.id !== winner) losers.set(file.id, winner);
  }
  return losers;
}

/**
 * Só move para a pasta do mês o que ainda está solto na raiz do OtherSide.
 * Arquivo que já está numa pasta AAAA-MM, ou em Fotos, não é mexido —
 * senão a pasta do mês muda de data a cada sincronização.
 */
export function shouldMoveIntoMonthFolder(
  file: { isFolder: boolean; parents: readonly string[] },
  rootFolderId: string,
  monthFolderIds: ReadonlySet<string>,
  fotosFolderIds: ReadonlySet<string>,
): boolean {
  if (file.isFolder || !rootFolderId) return false;
  if (file.parents.length === 0) return false;
  if (file.parents.some((parent) => monthFolderIds.has(parent))) return false;
  if (file.parents.some((parent) => fotosFolderIds.has(parent))) return false;
  return file.parents.includes(rootFolderId);
}

/**
 * mensagens.json só é reescrito quando o conteúdo mudou.
 * Com MD5 dos dois lados, compara o hash. Sem hash, o tamanho igual
 * evita regravar o arquivo (e a pasta) em toda sincronização.
 */
export function messagesNeedUpdate(
  local: { size: number; md5: string | null },
  remote: { size: number | null; md5: string | null } | null,
): boolean {
  if (!remote) return true;
  if (local.md5 && remote.md5) return local.md5.toLowerCase() !== remote.md5.toLowerCase();
  if (remote.size != null && remote.size === local.size) return false;
  return true;
}

export type MessageSnapshotMeta = {
  size: number;
  md5?: string | null;
};

export type RemoteMessageMeta = {
  size: number | null;
  md5?: string | null;
};

/** O que fazer com o mensagens.json que já está no Drive. */
export type MessageRestoreAction = 'absent' | 'current' | 'download';

/** Resultado de gravar o arquivo baixado no histórico local. */
export type MessageRestoreOutcome = 'restored' | 'unchanged' | 'failed' | 'unsupported';

/**
 * Sem arquivo no Drive, o aparelho segue podendo enviar o que tem.
 * Arquivo igual ao snapshot local não precisa ser baixado.
 * Qualquer diferença (ou histórico local vazio) baixa antes de regravar.
 */
export function messageRestoreAction(
  remote: RemoteMessageMeta | null,
  local: MessageSnapshotMeta | null,
): MessageRestoreAction {
  if (!remote) return 'absent';
  if (!local) return 'download';
  const needsUpdate = messagesNeedUpdate(
    { size: local.size, md5: local.md5 ?? null },
    { size: remote.size, md5: remote.md5 ?? null },
  );
  return needsUpdate ? 'download' : 'current';
}

/** Download cortado não entra no histórico. Sem tamanho conhecido, o JSON é que decide. */
export function isCompleteDownload(byteLength: number, remoteSize: number | null): boolean {
  if (!Number.isFinite(byteLength) || byteLength < 0) return false;
  if (remoteSize == null) return true;
  return byteLength === remoteSize;
}

/**
 * Só regrava o mensagens.json depois que o arquivo remoto entrou no histórico.
 * Falha de download deixa o Drive como está e tenta de novo no próximo sync.
 * APK antigo, sem a função nativa, não trava o envio que já existia.
 */
export function remoteHistoryIncorporated(
  action: MessageRestoreAction,
  outcome: MessageRestoreOutcome,
): boolean {
  if (action !== 'download') return true;
  return outcome !== 'failed';
}

/** Fica no arquivo já registrado. Se ele sumiu, usa o mais antigo que ainda existe. */
export function findMessagesFile(
  files: readonly RemoteFile[],
  rootFolderId: string,
  recordedId?: string,
): RemoteFile | null {
  if (recordedId) {
    const recorded = files.find((file) => file.id === recordedId && !file.isFolder);
    if (recorded) return recorded;
  }
  const matches = files.filter((file) => !file.isFolder && file.name === 'mensagens.json');
  const inRoot = matches.filter((file) => file.parents.includes(rootFolderId));
  const pool = inRoot.length > 0 ? inRoot : matches;
  const chosen = chooseFullestFolder(
    pool.map((file) => ({ id: file.id, createdTime: file.createdTime })),
    new Map(),
  );
  if (!chosen) return null;
  return pool.find((file) => file.id === chosen.id) ?? null;
}

/**
 * Ids no Drive para baixar um arquivo, do mais certo ao provável: o registrado para este
 * item, o de mesmo nome e tamanho e, por fim, os de mesmo nome e tamanho maior (o item no
 * aparelho pode ser uma cópia cortada; a versão inteira pode ter subido também).
 */
export function driveIdCandidates(
  record: Readonly<Record<string, string>>,
  id: string,
  fileName: string,
  sizeBytes: number,
): string[] {
  const out: string[] = [];
  const add = (value: string | undefined) => {
    if (value && !out.includes(value)) out.push(value);
  };
  add(record[id]);
  if (fileName && sizeBytes > 0) add(record[ledgerKey(fileName, sizeBytes)]);
  if (fileName) {
    const prefix = `ns:${fileName}:`;
    const larger: { size: number; driveId: string }[] = [];
    for (const key of Object.keys(record)) {
      if (!key.startsWith(prefix)) continue;
      const size = Number(key.slice(prefix.length));
      if (Number.isFinite(size) && size > sizeBytes) larger.push({ size, driveId: record[key] });
    }
    larger.sort((a, b) => b.size - a.size).forEach((entry) => add(entry.driveId));
  }
  return out;
}

const DAY_MS = 24 * 60 * 60 * 1000;
/** Fotos e documentos mais antigos que isto, confirmados no Drive, têm a cópia local apagada. */
export const EVICTION_WINDOW_MS = 7 * DAY_MS;
/** As fotos e vídeos mais recentes ficam inteiros no aparelho, seja qual for a idade. */
export const KEEP_RECENT_LOCAL_IMAGES = 300;
export const KEEP_RECENT_LOCAL_VIDEOS = 50;

/** Cópia que o OtherSide guarda no aparelho (índice de mídia preservada). */
export type LocalCopy = {
  id: string;
  fileName: string;
  sizeBytes: number;
  kind: string;
  originalModifiedAt?: number;
  preservedAt: number;
};

/**
 * Cópias locais antigas que podem sair do aparelho. Só entra a que está CONFIRMADA na
 * listagem atual do Drive: mesmo nome, mesmo tamanho e o id que o registro guarda (é por
 * esse id que o app baixa o arquivo de volta). O registro sozinho não basta — ele sobrevive
 * à troca de conta Google e a arquivos apagados no Drive.
 * Áudio nunca sai; as fotos e vídeos mais recentes também não, seja qual for a idade.
 */
export function localCopiesSafeToEvict<T extends LocalCopy>(
  items: readonly T[],
  record: Readonly<Record<string, string>>,
  driveIndex: ReadonlyMap<string, readonly RemoteFile[]>,
  now: number,
): T[] {
  const cutoff = now - EVICTION_WINDOW_MS;
  const whenOf = (item: LocalCopy) => item.originalModifiedAt || item.preservedAt;
  const candidates = items.filter((item) => item.kind !== 'audio').sort((a, b) => whenOf(b) - whenOf(a));
  const keptImages = new Set(
    candidates
      .filter((item) => item.kind === 'image')
      .slice(0, KEEP_RECENT_LOCAL_IMAGES)
      .map((item) => item.id),
  );
  const keptVideos = new Set(
    candidates
      .filter((item) => item.kind === 'video')
      .slice(0, KEEP_RECENT_LOCAL_VIDEOS)
      .map((item) => item.id),
  );
  const out: T[] = [];
  for (const item of candidates) {
    if (keptImages.has(item.id) || keptVideos.has(item.id)) continue;
    if (whenOf(item) >= cutoff) continue;
    if (!isConfirmedOnDrive(record, driveIndex, item)) continue;
    out.push(item);
  }
  return out;
}

function isConfirmedOnDrive(
  record: Readonly<Record<string, string>>,
  driveIndex: ReadonlyMap<string, readonly RemoteFile[]>,
  item: LocalCopy,
): boolean {
  if (!item.fileName || !Number.isFinite(item.sizeBytes) || item.sizeBytes <= 0) return false;
  const key = ledgerKey(item.fileName, item.sizeBytes);
  const listed = driveIndex.get(key);
  if (!listed || listed.length === 0) return false;
  const recorded = [record[item.id], record[key]].filter(Boolean);
  return listed.some((file) => recorded.includes(file.id));
}

export type LedgerScope = {
  record: Record<string, string>;
  /** Conta Google dona do registro. null enquanto nenhuma conta foi vista. */
  owner: string | null;
  /** Verdadeiro quando o registro era de outra conta e foi zerado. */
  reset: boolean;
};

/**
 * O registro do que já subiu vale para uma conta Google. Conta diferente da que gravou:
 * começa vazio, e a próxima sincronização o refaz a partir da listagem do Drive novo.
 * Registro antigo, sem dono gravado, passa a ser da conta atual. Sem conta, nada muda.
 */
export function scopeLedgerToAccount(
  record: Record<string, string>,
  owner: string | null,
  account: string | null,
): LedgerScope {
  if (!account) return { record, owner, reset: false };
  if (!owner || owner === account) return { record, owner: account, reset: false };
  return { record: {}, owner: account, reset: true };
}
