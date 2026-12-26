/**
 * Liga cada mensagem do WhatsApp (aviso capturado) ao arquivo de mídia copiado no aparelho.
 *
 * O aviso às vezes traz o arquivo (nota de voz, vídeo). Quando traz, a cópia local liga
 * pelo horário. Quando só chega o texto ("📷 Enviou 4 vídeos"), não inventamos o arquivo.
 * Foto, áudio e documento continuam pelo texto ("📷 Foto", "🎤 Mensagem de voz (0:12)",
 * "📄 Contrato.pdf") e pelo horário em que o WhatsApp gravou o arquivo. Por isso:
 * - documento: o nome do arquivo aparece no aviso e vira ligação exata;
 * - áudio e vídeo: o arquivo do mesmo tipo e da mesma conta (WhatsApp ou Business) gravado
 *   mais perto do aviso, dentro de uma janela, um arquivo por mensagem e na mesma ordem;
 * - foto: só o código nativo decide (NoticeImageLinker.kt), porque ele vê o aviso e a pasta.
 *   Aqui a foto sem `messageId` fica sem dono. Duas regras diferentes trocavam as fotos.
 *
 * Sem dependências do Expo para rodar nos testes do Node.
 */

export type LinkableKind = 'image' | 'audio' | 'document' | 'video';

/**
 * Vídeo desligado no app: avisos continuam como texto; sem captura, ligação, aba Vídeos
 * nem status "ainda não baixado". Arquivos já salvos / Drive não são apagados.
 */
export const VIDEO_CAPTURE_ENABLED = false;

export type LinkMessage = {
  id: string;
  conversation: string;
  sender: string;
  message: string;
  receivedAt: number;
  /** Quando o aviso apareceu no aparelho. Com o celular sem internet, é bem depois de `receivedAt`. */
  seenAt?: number;
  packageName: string;
  /** "video" quando o aviso trouxe o arquivo, mesmo com uma legenda qualquer. */
  attachmentKind?: string;
  /** Vídeo que esta conta enviou. Só liga arquivo da pasta Enviados. */
  outgoing?: boolean;
};

export type LinkMedia = {
  id: string;
  fileName: string;
  kind: string;
  /** Horário do arquivo (mtime / data no nome) — pode ser antigo em foto encaminhada ou da galeria. */
  moment: number;
  sizeBytes: number;
  sourcePackage?: string;
  origin?: string;
  /** Id da mensagem do WhatsApp ligada diretamente pelo código nativo, quando conhecido. */
  messageId?: string;
  /** O nativo tem certeza (veio no aviso ou pelo número do WhatsApp). Não precisa conferir o horário. */
  exactLink?: boolean;
  /** Quando o OtherSide copiou o arquivo. Serve de fallback se `moment` estiver longe do aviso. */
  preservedAt?: number;
  /** Horário real do arquivo. Foto usa este valor, não `preservedAt` nem horário reescrito. */
  fileModifiedAt?: number;
  /** Caminho do arquivo original no WhatsApp (derivado de sourceKey), para regra accounts/1001. */
  sourcePath?: string;
};

/** Quem mandou a mídia. `exact` é falso quando veio de uma sequência do mesmo remetente. */
export type MediaSender = {
  messageId: string;
  sender: string;
  conversation: string;
  packageName: string;
  receivedAt: number;
  exact: boolean;
};

export type MessageMediaLinks = {
  mediaByMessage: Map<string, string>;
  senderByMedia: Map<string, MediaSender>;
};

const MINUTE = 60 * 1000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

/** O WhatsApp às vezes grava o arquivo segundos antes de mostrar o aviso. */
export const MEDIA_BEFORE_MS = 2 * MINUTE;
/** Download automático lento (rede móvel, arquivo grande) ainda conta como a mesma mensagem. */
export const MEDIA_AFTER_MS = 30 * MINUTE;
/**
 * A cópia no app (`preservedAt`) pode ser depois do aviso: download manual ao abrir o chat,
 * ou FileObserver atrasado. Mais folgado que o mtime do arquivo.
 */
export const MEDIA_PRESERVE_AFTER_MS = 6 * HOUR;
/** Documento com o nome no aviso pode ser baixado bem depois, ao abrir a conversa. */
export const DOCUMENT_AFTER_MS = 7 * DAY;
/** Fotos e áudios seguidos (o aviso repetido vira uma só mensagem) ficam com o mesmo remetente. */
export const BURST_MS = 3 * MINUTE;

const IMAGE_EMOJI = /\u{1F4F7}|\u{1F4F8}|\u{1F5BC}/u;
const AUDIO_EMOJI = /\u{1F3A4}|\u{1F399}|\u{1F3B5}|\u{1F3B6}|\u{1F3A7}|\u{1F50A}/u;
const DOCUMENT_EMOJI = /\u{1F4C4}|\u{1F4CE}|\u{1F4D1}/u;
const VIDEO_EMOJI = /\u{1F3A5}|\u{1F4F9}|\u{1F3AC}/u;
const VIEW_ONCE = /visualiza[çc][aã]o [úu]nica|view once/i;
const VIDEO_LINE = /^(?:(?:enviou|sent)\s+)?(?:(?:um|uma|a|an|\d+)\s+)?v[ií]deos?(?:\s*\(?\d{1,2}:\d{2}(?::\d{2})?\)?)?$/i;
const VIDEO_CAPTION = /^v[ií]deo:\s+\S/i;

const IMAGE_WORDS = /^(?:(?:(?:enviou|sent)\s+)?(?:(?:um|uma|a|an|\d+)\s+)?(?:fotos?|imagens?|photos?|images?)|gif)$/i;
const AUDIO_WORDS =
  /^(?:(?:(?:enviou|sent)\s+)?(?:(?:um|uma|a|an|\d+)\s+)?(?:mensagem de voz|nota de voz|[áa]udios?|voice message|voice note))(?:\s*\(?\d{1,2}:\d{2}(?::\d{2})?\)?)?$/i;
const DOCUMENT_WORDS = /^(?:documento|document)$/i;
const MEDIA_PREFIX_LABELS =
  /^(?:foto|imagem|photo|image|v[ií]deo|[áa]udio|mensagem de voz|nota de voz|documento|document)$/i;

/** Texto sem o "Fulano: " que o WhatsApp põe na frente nas mensagens de grupo. */
function bodyOf(message: string): string {
  const latest = message.split('\n').pop()?.trim() ?? '';
  const colon = latest.indexOf(': ');
  if (colon > 0 && colon < 60) {
    const before = latest.slice(0, colon).trim();
    if (!MEDIA_PREFIX_LABELS.test(before)) {
      return latest.slice(colon + 2).trim();
    }
  }
  return latest;
}

function stripDecorations(text: string): string {
  return text
    .replace(/[\u{1F000}-\u{1FAFF}\u2600-\u27BF\uFE0F\u200D\uFFFC]/gu, ' ')
    .replace(/[^A-Za-z0-9\u00C0-\u024F:()\s]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

export function mediaKindOfMessage(message: string): LinkableKind | null {
  const body = bodyOf(message);
  if (!body || VIEW_ONCE.test(body)) return null;
  if (DOCUMENT_EMOJI.test(body)) return 'document';
  if (AUDIO_EMOJI.test(body)) return 'audio';
  // "📷 Enviou 4 vídeos" usa o emoji de foto. O texto é que diz que é vídeo.
  const plain = stripDecorations(body);
  if (VIDEO_EMOJI.test(body) || VIDEO_CAPTION.test(body) || VIDEO_LINE.test(plain)) {
    return VIDEO_CAPTURE_ENABLED ? 'video' : null;
  }
  if (IMAGE_EMOJI.test(body)) return 'image';
  if (DOCUMENT_WORDS.test(plain)) return 'document';
  if (AUDIO_WORDS.test(plain)) return 'audio';
  if (IMAGE_WORDS.test(plain)) return 'image';
  return null;
}

/** Tipo para ligar e abrir: o texto do aviso, ou o anexo que o código nativo identificou. */
const STICKER_WORDS =
  /^(?:(?:enviou|sent)\s+)?(?:(?:um|uma|a|an|\d+)\s+)?(?:figurinhas?|stickers?)$/i;

/** Aviso de figurinha. Não é foto e não abre JPEG. */
export function isStickerNotice(message: string): boolean {
  const body = bodyOf(message);
  if (!body) return false;
  return STICKER_WORDS.test(stripDecorations(body));
}

/** Horário real da foto. Sem `fileModifiedAt`, usa `moment`. */
export function imageFileTime(media: Pick<LinkMedia, 'moment' | 'fileModifiedAt'>): number {
  return media.fileModifiedAt && media.fileModifiedAt > 0 ? media.fileModifiedAt : media.moment;
}

/** A foto é gravada junto com a mensagem. Fora disso a ligação guardada é de uma versão antiga e errada. */
function imageFileInWindow(fileAt: number, message: Pick<LinkMessage, 'receivedAt' | 'seenAt'>): boolean {
  return [message.receivedAt, message.seenAt ?? 0].some(
    (moment) => moment > 0 && Math.abs(fileAt - moment) <= MEDIA_BEFORE_MS,
  );
}

function imageFileKey(media: Pick<LinkMedia, 'fileName' | 'sizeBytes' | 'sourcePath'>): string {
  const path = (media.sourcePath ?? '').split('|link|')[0];
  return `${path}|${media.fileName}|${media.sizeBytes}`;
}

export function messageMediaKind(message: string, attachmentKind?: string): LinkableKind | null {
  if (isStickerNotice(message)) return null;
  const fromText = mediaKindOfMessage(message);
  // O arquivo copiado manda quando o aviso usou o emoji de foto num vídeo de verdade.
  if (attachmentKind === 'video' && fromText !== 'audio' && fromText !== 'document') {
    return VIDEO_CAPTURE_ENABLED ? 'video' : null;
  }
  if (fromText) return fromText;
  if (attachmentKind === 'image' || attachmentKind === 'audio' || attachmentKind === 'document') {
    return attachmentKind;
  }
  return null;
}

const DOCUMENT_PAGE_SUFFIX = /\s*[(（•·]\s*\d+\s*(?:p[áa]ginas?|pages?)\s*[)）]?\s*$/i;
/** LRM/RLM, embeddings bidi e isolates — o WhatsApp injeta U+200E antes de "1 página". */
const INVISIBLE_BIDI = /[\u200E\u200F\u202A-\u202E\u2066-\u2069\u200B\uFEFF]/g;

export function stripInvisibleNameChars(value: string): string {
  return value.replace(INVISIBLE_BIDI, '');
}

/**
 * Texto do cartão sem sufixo "(1 página)" / bidi — o WhatsApp injeta no aviso
 * (Diagnóstico 1902: título mostrava "documento-2.pdf (1 página)").
 */
export function displayNotificationMessage(message: string): string {
  const cleaned = stripInvisibleNameChars(message);
  if (!DOCUMENT_EMOJI.test(cleaned) && !DOCUMENT_WORDS.test(cleaned.trim())) {
    return cleaned;
  }
  return cleaned
    .split('\n')
    .map((line) => line.replace(DOCUMENT_PAGE_SUFFIX, '').trimEnd())
    .join('\n')
    .trim();
}

/** Nome do documento mostrado no aviso ("📄 Contrato.pdf"), se houver. */
export function documentNameFromMessage(message: string): string | null {
  const body = bodyOf(stripInvisibleNameChars(message));
  const match = body.match(DOCUMENT_EMOJI);
  if (!match || match.index == null) return null;
  const name = body
    .slice(match.index + match[0].length)
    .replace(DOCUMENT_PAGE_SUFFIX, '')
    .trim();
  if (!name || DOCUMENT_WORDS.test(name)) return null;
  return name;
}

/**
 * Nome comparável: sem extensão, sem " (1)" de cópia, "_" como espaço, minúsculo.
 * Mantém o "-2" de nomes reais ("documento-2.pdf").
 */
export function normalizeDocumentName(name: string): string {
  return stripInvisibleNameChars(name)
    .trim()
    .toLowerCase()
    .replace(DOCUMENT_PAGE_SUFFIX, '')
    .replace(/\.[a-z0-9]{1,5}$/, '')
    .replace(/\s*\(\d+\)$/, '')
    .replace(/_/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/** Extensão limpa ("pdf") — ignora bidi e sufixo de página. */
export function documentExtensionOf(name: string): string {
  const cleaned = stripInvisibleNameChars(name).replace(DOCUMENT_PAGE_SUFFIX, '').trim();
  const match = cleaned.match(/\.([a-z0-9]{1,5})$/i);
  return match ? match[1].toLowerCase() : '';
}

const WHATSAPP_PACKAGE = 'com.whatsapp';
const WHATSAPP_BUSINESS_PACKAGE = 'com.whatsapp.w4b';

function normalizeWhatsAppPackage(packageName?: string | null): string {
  return packageName === WHATSAPP_BUSINESS_PACKAGE ? WHATSAPP_BUSINESS_PACKAGE : WHATSAPP_PACKAGE;
}

/** Caminho absoluto no disco a partir da sourceKey do nativo (`path|size` ou `path|size|link|id`). */
export function sourcePathFromSourceKey(sourceKey?: string | null): string {
  if (!sourceKey) return '';
  const pipe = sourceKey.indexOf('|');
  return pipe < 0 ? sourceKey : sourceKey.slice(0, pipe);
}

/** Pasta `.../com.whatsapp/WhatsApp/accounts/{id}/...` (não o Media principal). */
export function isPersonalMultiAccountPath(path: string): boolean {
  const lower = path.replace(/\\/g, '/').toLowerCase();
  return lower.includes('/com.whatsapp/whatsapp/accounts/');
}

/**
 * Mesma regra que o nativo (`accountsCompatible`): aviso Business com arquivo em
 * accounts/1001 do pacote pessoal continua compatível; aviso pessoal com mídia Business não.
 */
export function accountsCompatible(
  noticePackage: string | undefined | null,
  mediaPackage: string | undefined | null,
  sourcePath = '',
): boolean {
  const notice = normalizeWhatsAppPackage(noticePackage);
  const media = normalizeWhatsAppPackage(mediaPackage);
  const normalized = sourcePath.replace(/\\/g, '/').toLowerCase();
  if (normalized.includes('/download')) return true;
  if (!sourcePath) {
    if (!mediaPackage?.trim()) return false;
    return media === notice;
  }
  if (media === notice) return true;
  return (
    notice === WHATSAPP_BUSINESS_PACKAGE &&
    media === WHATSAPP_PACKAGE &&
    isPersonalMultiAccountPath(sourcePath)
  );
}

function accountOf(packageName?: string): string {
  return packageName === 'com.whatsapp.w4b' ? 'com.whatsapp.w4b' : 'com.whatsapp';
}

function mediaMatchesNotice(message: LinkMessage, media: Pick<LinkMedia, 'sourcePackage' | 'sourcePath'>): boolean {
  if (accountOf(media.sourcePackage) === accountOf(message.packageName)) return true;
  return accountsCompatible(message.packageName, media.sourcePackage, media.sourcePath ?? '');
}

/** Data AAAAMMDD do nome do WhatsApp, em dias desde 1970 (UTC), ou null. */
function dayFromName(fileName: string): number | null {
  const match = fileName.match(/(?:^|[-_])(20\d{2})(0[1-9]|1[0-2])(0[1-9]|[12]\d|3[01])(?:[-_.]|$)/);
  if (!match) return null;
  return Math.floor(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])) / DAY);
}

function localDay(timestamp: number): number {
  const date = new Date(timestamp);
  return Math.floor(Date.UTC(date.getFullYear(), date.getMonth(), date.getDate()) / DAY);
}

/** A data no nome do arquivo não pode estar longe do dia do aviso (exceto vídeo encaminhado). */
function sameDayByName(media: LinkMedia, receivedAt: number): boolean {
  if (media.kind === 'video') return true;
  const day = dayFromName(media.fileName);
  if (day == null) return true;
  return Math.abs(day - localDay(receivedAt)) <= 1;
}

type Pair = { message: LinkMessage; media: LinkMedia; cost: number; exact: boolean };

/**
 * Horário usado para ordenar e ligar: se o mtime do arquivo é antigo (câmera/encaminhado)
 * e a cópia no app é recente, vale a chegada — senão o cartão nunca encontra o arquivo.
 */
export function arrivalMoment(original: number, preserved: number): number {
  if (!original) return preserved;
  if (!preserved) return original;
  if (preserved - original > MEDIA_AFTER_MS) return preserved;
  return original;
}

/** Horários candidatos: mtime/chegada principal e, se distinto, a cópia no app. */
export function linkingMoments(media: Pick<LinkMedia, 'moment' | 'preservedAt'>): number[] {
  const moments = [media.moment];
  const preserved = media.preservedAt ?? 0;
  if (preserved > 0 && Math.abs(preserved - media.moment) > 1_000) moments.push(preserved);
  return moments;
}

function pairCost(message: LinkMessage, media: LinkMedia, kind: LinkableKind, docName: string | null): Pair | null {
  if (media.kind !== kind) return null;
  const sentFile = media.origin === 'sent';
  const outgoing = message.outgoing === true;
  if (sentFile !== outgoing) return null;
  if (sentFile && kind !== 'video') return null;
  if (!mediaMatchesNotice(message, media)) return null;

  if (kind === 'document' && docName) {
    if (normalizeDocumentName(media.fileName) === normalizeDocumentName(docName)) {
      let bestDoc: Pair | null = null;
      for (const moment of linkingMoments(media)) {
        const delta = moment - message.receivedAt;
        if (delta < -HOUR || delta > DOCUMENT_AFTER_MS) continue;
        const cost = Math.abs(delta) - DOCUMENT_AFTER_MS * 2;
        if (!bestDoc || cost < bestDoc.cost) {
          bestDoc = { message, media: { ...media, moment }, cost, exact: true };
        }
      }
      // Nome igual vence qualquer ligação só por horário.
      if (bestDoc) return bestDoc;
    }
  }

  if (!sameDayByName(media, message.receivedAt)) return null;

  let best: Pair | null = null;
  for (const moment of linkingMoments(media)) {
    const delta = moment - message.receivedAt;
    const afterLimit = moment === media.moment ? MEDIA_AFTER_MS : MEDIA_PRESERVE_AFTER_MS;
    if (delta < -MEDIA_BEFORE_MS || delta > afterLimit) continue;
    // Arquivo antes do aviso é menos provável que depois.
    const cost = delta >= 0 ? delta : -delta * 2;
    if (!best || cost < best.cost) {
      best = { message, media: { ...media, moment }, cost, exact: false };
    }
  }
  return best;
}

export function linkMessagesToMedia(
  messages: readonly LinkMessage[],
  media: readonly LinkMedia[],
): MessageMediaLinks {
  const messagesById = new Map<string, LinkMessage>();
  for (const message of messages) messagesById.set(message.id, message);

  const chosen = new Map<string, Pair>();
  const usedMedia = new Set<string>();
  const mediaByMessage = new Map<string, string>();
  const senderByMedia = new Map<string, MediaSender>();

  // 1. Ligações diretas gravadas pelo código nativo (id exato da mensagem): vencem qualquer heurística.
  const directByMessage = new Map<string, LinkMedia[]>();
  for (const item of media) {
    const targetId = item.messageId?.trim();
    if (!targetId) continue;
    const message = messagesById.get(targetId);
    if (!message) continue;
    if (!mediaMatchesNotice(message, item)) continue;
    if (item.kind === 'image') {
      if (isStickerNotice(message.message)) continue;
      if (!item.exactLink && !imageFileInWindow(imageFileTime(item), message)) continue;
    }
    const list = directByMessage.get(targetId);
    if (list) list.push(item);
    else directByMessage.set(targetId, [item]);
  }
  const claimedFiles = new Set<string>();
  const directEntries = [...directByMessage.entries()].sort((left, right) => {
    const leftMsg = messagesById.get(left[0]);
    const rightMsg = messagesById.get(right[0]);
    return (leftMsg?.receivedAt ?? 0) - (rightMsg?.receivedAt ?? 0);
  });
  for (const [messageId, items] of directEntries) {
    const message = messagesById.get(messageId);
    if (!message) continue;
    const available = items.filter((item) => item.kind !== 'image' || !claimedFiles.has(imageFileKey(item)));
    if (available.length === 0) continue;
    available.sort((a, b) => imageFileTime(a) - imageFileTime(b) || a.id.localeCompare(b.id));
    const primary = available[0];
    chosen.set(message.id, { message, media: primary, cost: -Number.MAX_SAFE_INTEGER, exact: true });
    for (const item of available) {
      usedMedia.add(item.id);
      if (item.kind === 'image') claimedFiles.add(imageFileKey(item));
      senderByMedia.set(item.id, senderOf(message, true));
    }
  }

  const byKind = new Map<string, LinkMedia[]>();
  for (const item of media) {
    if (usedMedia.has(item.id)) continue;
    if (item.kind === 'image' && claimedFiles.has(imageFileKey(item))) continue;
    // Foto fica no horário real. Áudio e documento ainda podem usar a cópia recente.
    const normalized: LinkMedia = item.kind === 'image'
      ? { ...item, moment: imageFileTime(item), fileModifiedAt: imageFileTime(item) }
      : {
          ...item,
          moment: arrivalMoment(item.moment, item.preservedAt ?? item.moment),
          preservedAt: item.preservedAt ?? item.moment,
        };
    const list = byKind.get(normalized.kind);
    if (list) list.push(normalized);
    else byKind.set(normalized.kind, [normalized]);
  }
  for (const list of byKind.values()) list.sort((a, b) => a.moment - b.moment);

  const pairs: Pair[] = [];
  for (const message of messages) {
    if (chosen.has(message.id)) continue;
    const kind = messageMediaKind(message.message, message.attachmentKind);
    if (!kind || kind === 'image') continue;
    const docName = kind === 'document' ? documentNameFromMessage(message.message) : null;
    const candidates = byKind.get(kind) ?? [];
    const start = docName ? 0 : firstAtOrAfter(candidates, message.receivedAt - MEDIA_BEFORE_MS);
    for (let index = start; index < candidates.length; index += 1) {
      const item = candidates[index];
      // Folga maior: preservedAt pode chegar horas depois (download ao abrir o chat).
      if (!docName && item.moment > message.receivedAt + MEDIA_PRESERVE_AFTER_MS) break;
      const pair = pairCost(message, item, kind, docName);
      if (pair) pairs.push(pair);
    }
  }

  pairs.sort((a, b) => a.cost - b.cost || a.media.id.localeCompare(b.media.id));
  for (const pair of pairs) {
    if (chosen.has(pair.message.id) || usedMedia.has(pair.media.id)) continue;
    chosen.set(pair.message.id, pair);
    usedMedia.add(pair.media.id);
  }

  keepChronologicalOrder(chosen);

  for (const pair of chosen.values()) {
    mediaByMessage.set(pair.message.id, pair.media.id);
    if (!senderByMedia.has(pair.media.id)) {
      senderByMedia.set(pair.media.id, senderOf(pair.message, true));
    }
  }

  attributeBursts(media, chosen, senderByMedia);
  return { mediaByMessage, senderByMedia };
}

function firstAtOrAfter(sorted: readonly LinkMedia[], moment: number): number {
  let low = 0;
  let high = sorted.length;
  while (low < high) {
    const mid = (low + high) >> 1;
    if (sorted[mid].moment < moment) low = mid + 1;
    else high = mid;
  }
  return low;
}

function senderOf(message: LinkMessage, exact: boolean): MediaSender {
  return {
    messageId: message.id,
    sender: message.sender,
    conversation: message.conversation,
    packageName: message.packageName,
    receivedAt: message.receivedAt,
    exact,
  };
}

/**
 * Duas fotos seguidas não podem trocar de mensagem: dentro de cada conta e tipo, as ligações
 * por horário seguem a ordem de chegada (a primeira mensagem fica com o primeiro arquivo).
 */
function keepChronologicalOrder(chosen: Map<string, Pair>): void {
  const groups = new Map<string, Pair[]>();
  for (const pair of chosen.values()) {
    if (pair.exact) continue;
    const direction = pair.media.origin === 'sent' ? 'sent' : 'received';
    const key = `${accountOf(pair.message.packageName)}|${pair.media.kind}|${direction}`;
    const group = groups.get(key);
    if (group) group.push(pair);
    else groups.set(key, [pair]);
  }
  for (const group of groups.values()) {
    if (group.length < 2) continue;
    const byMessage = [...group].sort((a, b) => a.message.receivedAt - b.message.receivedAt);
    const byMedia = [...group].sort((a, b) => a.media.moment - b.media.moment);
    const fits = byMessage.every((pair, index) => {
      const delta = byMedia[index].media.moment - pair.message.receivedAt;
      return delta >= -MEDIA_BEFORE_MS && delta <= MEDIA_PRESERVE_AFTER_MS;
    });
    if (!fits) continue;
    byMessage.forEach((pair, index) => {
      chosen.set(pair.message.id, { ...pair, media: byMedia[index].media });
    });
  }
}

/**
 * O WhatsApp junta mensagens iguais do mesmo contato ("🎤 Mensagem de voz" três vezes) num só aviso,
 * e o OtherSide guarda uma só mensagem. Os outros áudios da sequência ficam com o mesmo remetente.
 * Foto não entra: a seguinte costuma ser de outra pessoa e aparecia com o nome errado.
 */
function attributeBursts(
  media: readonly LinkMedia[],
  chosen: Map<string, Pair>,
  senderByMedia: Map<string, MediaSender>,
): void {
  const anchors = [...chosen.values()].filter((pair) => pair.media.kind !== 'document' && pair.media.kind !== 'image');
  if (anchors.length === 0) return;
  for (const item of media) {
    const itemSent = item.origin === 'sent';
    if (senderByMedia.has(item.id) || item.kind === 'document' || item.kind === 'image') continue;
    if (itemSent && item.kind !== 'video') continue;
    let best: Pair | null = null;
    let bestGap = Infinity;
    for (const anchor of anchors) {
      if (anchor.media.kind !== item.kind) continue;
      if (itemSent !== (anchor.message.outgoing === true)) continue;
      if (
        !accountsCompatible(
          anchor.message.packageName,
          item.sourcePackage,
          item.sourcePath ?? anchor.media.sourcePath ?? '',
        )
      ) {
        continue;
      }
      if (item.moment < anchor.message.receivedAt - MEDIA_BEFORE_MS) continue;
      const gap = Math.abs(item.moment - anchor.media.moment);
      if (gap <= BURST_MS && gap < bestGap) {
        best = anchor;
        bestGap = gap;
      }
    }
    if (best) senderByMedia.set(item.id, senderOf(best.message, false));
  }
}

/** Cópia mínima da mídia ligada, para achar no Drive depois que sair do índice do aparelho. */
export type StoredMedia = LinkMedia & { sender: MediaSender | null };

export type StoredLinks = {
  mediaByMessage: Record<string, string>;
  media: Record<string, StoredMedia>;
};

export const STORED_MEDIA_LIMIT = 4000;

export type MergedLinks = MessageMediaLinks & {
  mediaById: Map<string, LinkMedia>;
  stored: StoredLinks;
};

/**
 * Recalcula as ligações com o que está no aparelho agora e completa com as já guardadas:
 * mensagem que saiu do histórico (teto de 200 por conta) ou mídia que saiu do índice
 * continuam ligadas, e a mídia ainda abre pelo Drive.
 */
export function mergeLinks(
  messages: readonly LinkMessage[],
  currentMedia: readonly LinkMedia[],
  stored: StoredLinks,
): MergedLinks {
  const messagesById = new Map(messages.map((item) => [item.id, item]));
  const currentIds = new Set(currentMedia.map((item) => item.id));
  /** Foto ainda no aparelho: vale o que o nativo diz agora, não o que foi guardado antes. */
  const staleImage = (mediaId: string, messageId: string): boolean => {
    const item = mediaById.get(mediaId);
    if (item?.kind !== 'image') return false;
    if ((item.exactLink || currentIds.has(mediaId)) && item.messageId !== messageId) return true;
    if (item.exactLink) return false;
    const message = messagesById.get(messageId);
    return message != null && (isStickerNotice(message.message) || !imageFileInWindow(imageFileTime(item), message));
  };
  const mediaById = new Map<string, LinkMedia>();
  const currentBySource = new Map<string, string>();
  for (const item of currentMedia) {
    mediaById.set(item.id, item);
    currentBySource.set(sourceIdentity(item), item.id);
  }
  // Uma cópia cortada trocada pela inteira some do índice; a ligação passa para a inteira.
  const replacedBy = new Map<string, string>();
  for (const [id, item] of Object.entries(stored.media)) {
    if (mediaById.has(id)) continue;
    const replacement = currentBySource.get(sourceIdentity(item));
    if (replacement) {
      replacedBy.set(id, replacement);
      continue;
    }
    const { sender: _sender, ...media } = item;
    mediaById.set(id, media);
  }

  const computed = linkMessagesToMedia(messages, [...mediaById.values()]);
  const mediaByMessage = new Map(computed.mediaByMessage);
  const senderByMedia = new Map(computed.senderByMedia);

  const usedMedia = new Set(mediaByMessage.values());
  for (const [messageId, storedId] of Object.entries(stored.mediaByMessage)) {
    const mediaId = replacedBy.get(storedId) ?? storedId;
    if (mediaByMessage.has(messageId) || usedMedia.has(mediaId) || !mediaById.has(mediaId)) continue;
    if (staleImage(mediaId, messageId)) continue;
    const media = mediaById.get(mediaId);
    if (messagesById.has(messageId) && media?.kind === 'image') {
      const already = [...mediaByMessage.values()].some((id) => {
        const other = mediaById.get(id);
        return other?.kind === 'image' && imageFileKey(other) === imageFileKey(media);
      });
      if (already) continue;
    }
    mediaByMessage.set(messageId, mediaId);
    usedMedia.add(mediaId);
  }
  for (const [storedId, item] of Object.entries(stored.media)) {
    const id = replacedBy.get(storedId) ?? storedId;
    if (!senderByMedia.has(id) && item.sender && !staleImage(id, item.sender.messageId)) {
      senderByMedia.set(id, item.sender);
    }
  }

  const keep = [...new Set([...senderByMedia.keys(), ...mediaByMessage.values()])]
    .map((id) => mediaById.get(id))
    .filter((item): item is LinkMedia => item != null)
    .sort((a, b) => b.moment - a.moment)
    .slice(0, STORED_MEDIA_LIMIT);
  const keptIds = new Set(keep.map((item) => item.id));

  const next: StoredLinks = { mediaByMessage: {}, media: {} };
  for (const item of keep) {
    next.media[item.id] = {
      id: item.id,
      fileName: item.fileName,
      kind: item.kind,
      moment: item.moment,
      sizeBytes: item.sizeBytes,
      sourcePackage: item.sourcePackage,
      origin: item.origin,
      ...(item.messageId ? { messageId: item.messageId } : {}),
      ...(item.exactLink ? { exactLink: true } : {}),
      ...(item.preservedAt ? { preservedAt: item.preservedAt } : {}),
      ...(item.fileModifiedAt ? { fileModifiedAt: item.fileModifiedAt } : {}),
      ...(item.sourcePath ? { sourcePath: item.sourcePath } : {}),
      sender: senderByMedia.get(item.id) ?? null,
    };
  }
  for (const [messageId, mediaId] of mediaByMessage) {
    if (keptIds.has(mediaId)) next.mediaByMessage[messageId] = mediaId;
  }

  return { mediaByMessage, senderByMedia, mediaById, stored: next };
}

/** Vídeos copiados do mesmo aviso, na ordem em que chegaram. Um por arquivo, sem inventar. */
export function videosForMessage(
  messageId: string,
  senderByMedia: ReadonlyMap<string, MediaSender>,
  mediaById: ReadonlyMap<string, Pick<LinkMedia, 'kind' | 'moment'>>,
): string[] {
  const found: { id: string; moment: number }[] = [];
  for (const [id, sender] of senderByMedia) {
    if (sender.messageId !== messageId) continue;
    const item = mediaById.get(id);
    if (item?.kind !== 'video') continue;
    found.push({ id, moment: item.moment });
  }
  found.sort((a, b) => a.moment - b.moment || a.id.localeCompare(b.id));
  return found.map((item) => item.id);
}

function sourceIdentity(item: Pick<LinkMedia, 'kind' | 'fileName' | 'sourcePackage'>): string {
  return `${item.kind}|${accountOf(item.sourcePackage)}|${item.fileName}`;
}

/** "Ana" ou "Ana · Família" quando a mensagem veio de um grupo. */
export function senderLabel(sender: Pick<MediaSender, 'sender' | 'conversation'>): string {
  const who = sender.sender.trim();
  const chat = sender.conversation.trim();
  if (!chat || chat.toLowerCase() === who.toLowerCase()) return who || chat;
  if (!who) return chat;
  return `${who} · ${chat}`;
}
