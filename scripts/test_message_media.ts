import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  displayNotificationMessage,
  documentNameFromMessage,
  linkMessagesToMedia,
  mediaKindOfMessage,
  mergeLinks,
  messageMediaKind,
  normalizeDocumentName,
  videosForMessage,
  senderLabel,
  type LinkMedia,
  type LinkMessage,
} from '../lib/messageMedia.ts';
import {
  WHATSAPP_BUSINESS_PACKAGE,
  WHATSAPP_PACKAGE,
} from '../lib/whatsappAccount.ts';

const BASE = new Date(2026, 10, 14, 10, 0, 0).getTime();
const MIN = 60 * 1000;

function message(id: string, text: string, minutes: number, extra: Partial<LinkMessage> = {}): LinkMessage {
  return {
    id,
    conversation: extra.conversation ?? 'Ana',
    sender: extra.sender ?? 'Ana',
    message: text,
    receivedAt: extra.receivedAt ?? BASE + minutes * MIN,
    seenAt: extra.seenAt,
    packageName: extra.packageName ?? 'com.whatsapp',
    attachmentKind: extra.attachmentKind,
    outgoing: extra.outgoing,
  };
}

function media(id: string, fileName: string, kind: string, minutes: number, extra: Partial<LinkMedia> = {}): LinkMedia {
  return {
    id,
    fileName,
    kind,
    moment: extra.moment ?? BASE + minutes * MIN,
    sizeBytes: extra.sizeBytes ?? 1000,
    sourcePackage: extra.sourcePackage ?? 'com.whatsapp',
    origin: extra.origin ?? 'received',
    messageId: extra.messageId,
    exactLink: extra.exactLink,
    preservedAt: extra.preservedAt,
    fileModifiedAt: extra.fileModifiedAt,
    sourcePath: extra.sourcePath,
  };
}

const ACCOUNTS_DOC_PATH =
  '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/' +
  'Media/WhatsApp Documents/Private/documento-2.pdf';
const ACCOUNTS_PHOTO_PATH =
  '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/' +
  'Media/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg';

test('reconhece foto, áudio e documento pelo texto do aviso', () => {
  assert.equal(mediaKindOfMessage('📷 Foto'), 'image');
  assert.equal(mediaKindOfMessage('📷 olha isso'), 'image');
  assert.equal(mediaKindOfMessage('🎤 Mensagem de voz (0:12)'), 'audio');
  assert.equal(mediaKindOfMessage('🎵 Áudio'), 'audio');
  assert.equal(mediaKindOfMessage('Mensagem de voz (1:05)'), 'audio');
  assert.equal(mediaKindOfMessage('📄 Contrato.pdf'), 'document');
  assert.equal(mediaKindOfMessage('Bia: 📷 Foto'), 'image');
  assert.equal(mediaKindOfMessage('bom dia, manda a foto'), null);
  assert.equal(mediaKindOfMessage('📷 Visualização única'), null);
  // Vídeo desligado: texto de vídeo não vira mídia ligável (cartão fica só texto).
  assert.equal(mediaKindOfMessage('📷 Enviou 4 vídeos'), null);
  assert.equal(mediaKindOfMessage('Enviou um vídeo'), null);
  assert.equal(mediaKindOfMessage('🎥 Vídeo (0:12)'), null);
  assert.equal(mediaKindOfMessage('Vídeo • 0:12'), null);
  assert.equal(mediaKindOfMessage('Vídeo (1:02:03)'), null);
  assert.equal(mediaKindOfMessage('📷 Vídeo'), null);
  assert.equal(mediaKindOfMessage('Bia: 📷 Enviou 4 vídeos'), null);
  assert.equal(mediaKindOfMessage('📷 Enviou 4 fotos'), 'image');
  assert.equal(mediaKindOfMessage('bom dia, manda o vídeo'), null);
  assert.equal(mediaKindOfMessage('vídeo omitido'), null);
  assert.equal(messageMediaKind('olha o jogo', 'video'), null);
  assert.equal(messageMediaKind('olha o jogo'), null);
  assert.equal(messageMediaKind('📷 Foto', 'video'), null);
  assert.equal(messageMediaKind('📷 Foto'), 'image');
});

test('1902 título do cartão sem sufixo de página', () => {
  assert.equal(
    displayNotificationMessage('📄 documento-2.pdf (1 página)'),
    '📄 documento-2.pdf',
  );
  assert.equal(
    displayNotificationMessage('📄 documento-2.pdf (\u200E1 página)'),
    '📄 documento-2.pdf',
  );
  assert.equal(displayNotificationMessage('📷 Enviou uma foto'), '📷 Enviou uma foto');
});

test('lê o nome do documento no aviso', () => {
  assert.equal(documentNameFromMessage('📄 Contrato Final.pdf'), 'Contrato Final.pdf');
  assert.equal(documentNameFromMessage('📄 Relatório.pdf (3 páginas)'), 'Relatório.pdf');
  assert.equal(documentNameFromMessage('📄 Documento'), null);
  assert.equal(
    documentNameFromMessage('Luiz Gianelli: 📄 Boleto 11_2026.pdf'),
    'Boleto 11_2026.pdf',
  );
  assert.equal(documentNameFromMessage('📄 documento-2.pdf (1 página)'), 'documento-2.pdf');
  assert.equal(documentNameFromMessage('📄 documento-2.pdf (2 pages)'), 'documento-2.pdf');
  // Diagnóstico 1.0.30: U+200E (LRM) entre "(" e "1" quebrava o strip do sufixo.
  assert.equal(
    documentNameFromMessage('📄 documento-2.pdf (\u200E1 página)'),
    'documento-2.pdf',
  );
  assert.equal(
    normalizeDocumentName('documento-2.pdf (\u200E1 página)'),
    'documento-2',
  );
});

test('nome do documento ignora underscore vs espaço e mantém o -2', () => {
  assert.equal(normalizeDocumentName('Boleto 11_2026.pdf'), normalizeDocumentName('Boleto_11_2026.pdf'));
  assert.equal(normalizeDocumentName('documento-2.pdf'), 'documento-2');
  assert.equal(normalizeDocumentName('documento-2 (1).pdf'), 'documento-2');
  assert.equal(normalizeDocumentName('documento-2.pdf'), normalizeDocumentName('documento-2 (1).pdf'));
});

test('FR 0223 Business: aviso com (1 página) liga ao PDF no disco', () => {
  const card = message('fr-doc', '📄 documento-2.pdf (1 página)', 0, {
    packageName: 'com.whatsapp.w4b',
    conversation: 'FR 0223',
    sender: 'FR 0223',
    attachmentKind: 'document',
  });
  const file = media('pdf', 'documento-2.pdf', 'document', 1, {
    sourcePackage: 'com.whatsapp.w4b',
    origin: 'received',
    sizeBytes: 40_000,
    preservedAt: BASE + 2 * MIN,
  });
  const renamed = media('pdf-copy', 'documento-2 (1).pdf', 'document', 1.5, {
    sourcePackage: 'com.whatsapp.w4b',
    origin: 'received',
    sizeBytes: 40_000,
    preservedAt: BASE + 3 * MIN,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.get('fr-doc'), 'pdf');
  const linksRenamed = linkMessagesToMedia([card], [renamed]);
  assert.equal(linksRenamed.mediaByMessage.get('fr-doc'), 'pdf-copy');
});

test('grupo CFL liga boleto pelo nome mesmo com mtime antigo', () => {
  const links = linkMessagesToMedia(
    [
      message('cfl', 'Luiz Gianelli: 📄 Boleto 11_2026.pdf', 0, {
        sender: 'Luiz Gianelli',
        conversation: 'CFL',
        attachmentKind: 'document',
      }),
    ],
    [
      media('boleto', 'Boleto 11_2026.pdf', 'document', -20 * 24 * 60, {
        preservedAt: BASE + 5 * MIN,
      }),
    ],
  );
  assert.equal(links.mediaByMessage.get('cfl'), 'boleto');
});

test('liga cada mensagem ao arquivo mais próximo do mesmo tipo', () => {
  const links = linkMessagesToMedia(
    [message('m-foto', '📷 Foto', 0), message('m-audio', '🎤 Mensagem de voz (0:10)', 1, { sender: 'Caio', conversation: 'Caio' })],
    [
      media('img', 'IMG-20261114-WA0001.jpg', 'image', 0.2, { messageId: 'm-foto' }),
      media('aud', 'PTT-20261114-WA0002.opus', 'audio', 1.1),
      media('img-velha', 'IMG-20261114-WA0000.jpg', 'image', -40),
    ],
  );
  assert.equal(links.mediaByMessage.get('m-foto'), 'img');
  assert.equal(links.mediaByMessage.get('m-audio'), 'aud');
  assert.equal(links.senderByMedia.get('aud')?.sender, 'Caio');
  assert.equal(links.senderByMedia.has('img-velha'), false);
});

test('áudios seguidos de pessoas diferentes ficam na ordem de chegada', () => {
  const links = linkMessagesToMedia(
    [
      message('ana', '🎤 Mensagem de voz (0:10)', 0, { sender: 'Ana', conversation: 'Ana' }),
      message('bia', '🎤 Mensagem de voz (0:12)', 1, { sender: 'Bia', conversation: 'Bia' }),
    ],
    [media('primeira', 'PTT-20261114-WA0010.opus', 'audio', 0.9), media('segunda', 'PTT-20261114-WA0011.opus', 'audio', 1.2)],
  );
  assert.equal(links.mediaByMessage.get('ana'), 'primeira');
  assert.equal(links.mediaByMessage.get('bia'), 'segunda');
});

test('1902 Business: ligação nativa por messageId mantém PDF em accounts 1001', () => {
  const noticeAt = 1_796_076_113_953;
  const fileAt = 1_796_071_531_146;
  const card = message('fdc2801c8ffa', '📄 documento-2.pdf (1 página)', 0, {
    packageName: WHATSAPP_BUSINESS_PACKAGE,
    conversation: 'FR 0223',
    sender: 'FR 0223',
    attachmentKind: 'document',
    receivedAt: noticeAt,
  });
  const file = media('pdf-1745', 'documento-2.pdf', 'document', 0, {
    sourcePackage: WHATSAPP_PACKAGE,
    messageId: 'fdc2801c8ffa',
    sizeBytes: 55_489,
    moment: fileAt,
    preservedAt: noticeAt,
    sourcePath: ACCOUNTS_DOC_PATH,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.get('fdc2801c8ffa'), 'pdf-1745');
  const merged = mergeLinks([card], [file], { mediaByMessage: {}, media: {} });
  assert.equal(merged.mediaByMessage.get('fdc2801c8ffa'), 'pdf-1745');
});

test('1748 Business: ligação nativa por messageId mantém foto em accounts 1001 Sent', () => {
  const noticeAt = 1_796_071_541_000;
  const fileAt = 1_796_071_541_973;
  const card = message('fdc2801c8ffa-photo', '📷 Enviou uma foto', 0, {
    packageName: WHATSAPP_BUSINESS_PACKAGE,
    conversation: 'FR 0223',
    sender: 'FR 0223',
    attachmentKind: 'image',
    receivedAt: noticeAt,
  });
  const file = media('foto-1001', 'IMG-20261130-WA0100.jpg', 'image', 0, {
    sourcePackage: WHATSAPP_PACKAGE,
    messageId: 'fdc2801c8ffa-photo',
    sizeBytes: 87_834,
    moment: fileAt,
    preservedAt: noticeAt,
    sourcePath: ACCOUNTS_PHOTO_PATH,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.get('fdc2801c8ffa-photo'), 'foto-1001');
});

test('1902 Business: heurística pelo nome liga PDF accounts quando messageId vazio', () => {
  const noticeAt = 1_796_076_113_953;
  const card = message('doc-heur', '📄 documento-2.pdf (1 página)', 0, {
    packageName: WHATSAPP_BUSINESS_PACKAGE,
    conversation: 'FR 0223',
    attachmentKind: 'document',
    receivedAt: noticeAt,
  });
  const file = media('pdf-h', 'documento-2.pdf', 'document', 0, {
    sourcePackage: WHATSAPP_PACKAGE,
    sizeBytes: 55_489,
    moment: 1_796_071_531_146,
    preservedAt: noticeAt,
    sourcePath: ACCOUNTS_DOC_PATH,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.get('doc-heur'), 'pdf-h');
});

test('não liga arquivo de outra conta, enviado ou fora da janela', () => {
  const links = linkMessagesToMedia(
    [message('m', '📷 Foto', 0)],
    [
      media('business', 'IMG-20261114-WA0001.jpg', 'image', 0.1, { sourcePackage: 'com.whatsapp.w4b' }),
      media('enviada', 'IMG-20261114-WA0002.jpg', 'image', 0.1, { origin: 'sent' }),
      media('tarde', 'IMG-20261114-WA0003.jpg', 'image', 45),
      media('outro-dia', 'IMG-20261110-WA0004.jpg', 'image', 0.2),
    ],
  );
  assert.equal(links.mediaByMessage.has('m'), false);
});

test('documento liga pelo nome mesmo baixado horas depois', () => {
  const links = linkMessagesToMedia(
    [message('doc', '📄 Contrato.pdf', 0), message('outro', '📄 Boleto.pdf', 0.5)],
    [
      media('boleto', 'Boleto.pdf', 'document', 1),
      media('contrato', 'Contrato(1).pdf', 'document', 180),
    ],
  );
  assert.equal(links.mediaByMessage.get('doc'), 'contrato');
  assert.equal(links.mediaByMessage.get('outro'), 'boleto');
});

test('áudios repetidos do mesmo contato herdam o remetente da mensagem', () => {
  const links = linkMessagesToMedia(
    [message('ana', '🎤 Mensagem de voz (0:03)', 0)],
    [
      media('f1', 'PTT-20261114-WA0001.opus', 'audio', 0.1),
      media('f2', 'PTT-20261114-WA0002.opus', 'audio', 0.3),
      media('longe', 'PTT-20261114-WA0003.opus', 'audio', 20),
    ],
  );
  assert.equal(links.mediaByMessage.get('ana'), 'f1');
  assert.equal(links.senderByMedia.get('f2')?.sender, 'Ana');
  assert.equal(links.senderByMedia.get('f2')?.exact, false);
  assert.equal(links.senderByMedia.has('longe'), false);
});

test('ligação guardada sobrevive à saída da mensagem e da mídia do aparelho', () => {
  const first = mergeLinks(
    [message('m', '🎤 Mensagem de voz (0:03)', 0, { sender: 'Rui', conversation: 'Obra' })],
    [media('a', 'PTT-20261114-WA0001.opus', 'audio', 0.1)],
    { mediaByMessage: {}, media: {} },
  );
  assert.equal(first.stored.mediaByMessage.m, 'a');

  const later = mergeLinks([], [], first.stored);
  assert.equal(later.mediaByMessage.get('m'), 'a');
  assert.equal(later.senderByMedia.get('a')?.sender, 'Rui');
  assert.equal(later.mediaById.get('a')?.fileName, 'PTT-20261114-WA0001.opus');
});

test('nota de voz sem nome de arquivo liga pelo horário e não cruza de conta', () => {
  const links = linkMessagesToMedia(
    [
      message('pessoal', 'Mensagem de voz (0:52)', 0, {
        sender: 'Alexandre Corretor',
        conversation: 'Alexandre Corretor',
      }),
      message('business', 'Mensagem de voz (0:28)', 1, {
        packageName: 'com.whatsapp.w4b',
        sender: 'Loja',
        conversation: 'Loja',
      }),
    ],
    [
      media('voz', 'voz-1731600000000.opus', 'audio', 0),
      media('biz', 'PTT-20261114-WA0009.opus', 'audio', 1, { sourcePackage: 'com.whatsapp.w4b' }),
      media('outra-conta', 'AUD-20261114-WA0001.opus', 'audio', 0, { sourcePackage: 'com.whatsapp.w4b' }),
    ],
  );
  assert.equal(links.mediaByMessage.get('pessoal'), 'voz');
  assert.equal(links.mediaByMessage.get('business'), 'biz');
  assert.equal(links.senderByMedia.get('voz')?.sender, 'Alexandre Corretor');
});

test('enviou 4 vídeos não liga arquivo com vídeo desligado', () => {
  const links = linkMessagesToMedia(
    [
      message('grupo', '📷 Enviou 4 vídeos', 0, {
        conversation: 'Qualidade superior (Grupo 5 do Song)',
        sender: 'Song',
        packageName: 'com.whatsapp.w4b',
      }),
    ],
    [
      media('v1', 'VID-20261114-WA0001.mp4', 'video', 0, { sourcePackage: 'com.whatsapp.w4b' }),
      media('v2', 'VID-20261114-WA0002.mp4', 'video', 0.05, { sourcePackage: 'com.whatsapp.w4b' }),
    ],
  );
  assert.equal(links.mediaByMessage.has('grupo'), false);
  assert.deepEqual(videosForMessage('grupo', links.senderByMedia, new Map()), []);
});

test('aviso só com o texto não ganha vídeo inventado', () => {
  const links = linkMessagesToMedia(
    [message('so-texto', '📷 Enviou 4 vídeos', 0, { packageName: 'com.whatsapp.w4b' })],
    [media('foto', 'IMG-20261129-WA0001.jpg', 'image', 0, { sourcePackage: 'com.whatsapp.w4b' })],
  );
  assert.equal(links.mediaByMessage.has('so-texto'), false);
  assert.deepEqual(videosForMessage('so-texto', links.senderByMedia, new Map()), []);
});

test('legenda com anexo de vídeo não liga com vídeo desligado', () => {
  const links = linkMessagesToMedia(
    [message('legenda', 'olha o jogo', 0, { packageName: 'com.whatsapp', attachmentKind: 'video' })],
    [media('clip', 'VID-20261114-WA0008.mp4', 'video', 0.1)],
  );
  assert.equal(links.mediaByMessage.has('legenda'), false);
});

test('rótulo do remetente inclui o grupo só quando difere', () => {
  assert.equal(senderLabel({ sender: 'Ana', conversation: 'Ana' }), 'Ana');
  assert.equal(senderLabel({ sender: 'Ana', conversation: 'Família' }), 'Ana · Família');
});

test('cópia cortada trocada pela inteira mantém a ligação e o remetente', () => {
  const first = mergeLinks(
    [message('m', '📷 Foto', 0, { sender: 'Bruno', conversation: 'Grupo VIP' })],
    [media('cortada', 'IMG-20261114-WA0071.jpg', 'image', 0.1, { sizeBytes: 65536, messageId: 'm' })],
    { mediaByMessage: {}, media: {} },
  );
  assert.equal(first.stored.mediaByMessage.m, 'cortada');

  const later = mergeLinks([], [media('inteira', 'IMG-20261114-WA0071.jpg', 'image', 0.1, { sizeBytes: 250000, messageId: 'm' })], first.stored);
  assert.equal(later.mediaByMessage.get('m'), 'inteira');
  assert.equal(later.senderByMedia.get('inteira')?.sender, 'Bruno');
  assert.equal(later.mediaById.has('cortada'), false);
});

test('vídeo enviado não liga com vídeo desligado', () => {
  const outgoing = message('envio', 'Enviou 2 vídeos', 0, {
    conversation: 'Amor',
    sender: 'Amor',
    outgoing: true,
    attachmentKind: 'video',
  });
  const incoming = message('recebido', 'Enviou um vídeo', 0, {
    conversation: 'Amor',
    sender: 'Amor',
    attachmentKind: 'video',
  });
  const sentA = media('a', 'VID-A.mp4', 'video', 0.1, { origin: 'sent' });
  const received = media('c', 'VID-C.mp4', 'video', 0.1, { origin: 'received' });
  const links = linkMessagesToMedia([outgoing, incoming], [sentA, received]);
  assert.equal(links.mediaByMessage.has(outgoing.id), false);
  assert.equal(links.mediaByMessage.has(incoming.id), false);
});

test('reconhece grupo sem emoji, legendas com attachmentKind e frases novas', () => {
  assert.equal(mediaKindOfMessage('João: Foto'), 'image');
  assert.equal(mediaKindOfMessage('João: Mensagem de voz (0:12)'), 'audio');
  assert.equal(mediaKindOfMessage('João: Vídeo (0:15)'), null);
  assert.equal(mediaKindOfMessage('João: Enviou um vídeo'), null);
  assert.equal(mediaKindOfMessage('📸 Foto'), 'image');
  assert.equal(mediaKindOfMessage('🎙️ Mensagem de voz (1:02:03)'), 'audio');
  assert.equal(mediaKindOfMessage('Mensagem de voz • 0:12'), 'audio');
  assert.equal(mediaKindOfMessage('Enviou uma foto'), 'image');
  assert.equal(mediaKindOfMessage('Sent a photo'), 'image');
  assert.equal(mediaKindOfMessage('Sent a video'), null);
  assert.equal(mediaKindOfMessage('Sent 2 videos'), null);
  assert.equal(mediaKindOfMessage('Enviou um áudio'), 'audio');
  assert.equal(mediaKindOfMessage('Vídeo: olha o gol'), null);
  assert.equal(messageMediaKind('olha essa foto', 'image'), 'image');
  assert.equal(messageMediaKind('ouve aí', 'audio'), 'audio');
  assert.equal(messageMediaKind('segue o contrato', 'document'), 'document');
});

test('ligação direta por messageId vence data antiga no nome e agrupa múltiplos vídeos', () => {
  const msg = message('msg-vid', 'Enviou 2 vídeos', 0, {
    conversation: 'Amor',
    sender: 'Amor',
    outgoing: true,
    attachmentKind: 'video',
  });
  const oldNamedA = media('v-old-a', 'VID_20261001_120000.mp4', 'video', 45, {
    origin: 'sent',
    messageId: 'msg-vid',
  });
  const oldNamedB = media('v-old-b', 'VID_20260915_090000.mp4', 'video', 46, {
    origin: 'sent',
    messageId: 'msg-vid',
  });
  const wrongAccount = media('v-biz', 'VID_20261001_120000.mp4', 'video', 0, {
    origin: 'sent',
    sourcePackage: 'com.whatsapp.w4b',
    messageId: 'msg-vid',
  });

  const links = linkMessagesToMedia([msg], [oldNamedA, oldNamedB, wrongAccount]);
  const catalog = new Map([oldNamedA, oldNamedB, wrongAccount].map((item) => [item.id, item]));
  assert.equal(links.mediaByMessage.get('msg-vid'), 'v-old-a');
  assert.deepEqual(videosForMessage('msg-vid', links.senderByMedia, catalog), ['v-old-a', 'v-old-b']);
  assert.equal(links.senderByMedia.has('v-biz'), false);
});

test('vídeo encaminhado não liga com vídeo desligado', () => {
  const msg = message('m-fwd', '🎥 Vídeo', 0);
  const forwarded = media('fwd-vid', 'VID_20261010_081500.mp4', 'video', 0.2);
  const links = linkMessagesToMedia([msg], [forwarded]);
  assert.equal(links.mediaByMessage.has('m-fwd'), false);
});

test('foto e áudio com messageId direto aparecem ligados no cartão mesmo sem emoji no texto', () => {
  const photo = message('m-caption-photo', 'olha isso', 0, { attachmentKind: 'image' });
  const voice = message('m-caption-audio', 'ouve', 1, {
    sender: 'Caio',
    conversation: 'Caio',
    attachmentKind: 'audio',
  });
  const photoFile = media('p1', 'foto-aviso.jpg', 'image', 0, { messageId: 'm-caption-photo' });
  const audioFile = media('a1', 'voz-aviso.opus', 'audio', 1, { messageId: 'm-caption-audio' });
  const links = linkMessagesToMedia([photo, voice], [photoFile, audioFile]);
  assert.equal(links.mediaByMessage.get('m-caption-photo'), 'p1');
  assert.equal(links.mediaByMessage.get('m-caption-audio'), 'a1');
  assert.equal(messageMediaKind(photo.message, photo.attachmentKind), 'image');
  assert.equal(messageMediaKind(voice.message, voice.attachmentKind), 'audio');
});

test('Tauste: foto com mtime antigo não liga pelo preservedAt', () => {
  const first = message('tauste-1', '📷 Enviou uma foto', 0, {
    conversation: 'Tauste',
    sender: 'Tauste',
    attachmentKind: 'image',
  });
  const second = message('tauste-2', '📷 Enviou uma foto', 0.05, {
    conversation: 'Tauste',
    sender: 'Tauste',
    attachmentKind: 'image',
  });
  // mtime de manhã (câmera); cópia no app perto do aviso das 14:23
  const morning = -180;
  const photoA = media('img-a', 'IMG-20261114-WA0100.jpg', 'image', morning, {
    preservedAt: BASE + 0.2 * MIN,
  });
  const photoB = media('img-b', 'IMG-20261114-WA0101.jpg', 'image', morning - 1, {
    preservedAt: BASE + 0.4 * MIN,
  });
  const links = linkMessagesToMedia([first, second], [photoA, photoB]);
  assert.equal(links.mediaByMessage.has('tauste-1'), false);
  assert.equal(links.mediaByMessage.has('tauste-2'), false);
});

test('áudio PTT e documento com mtime antigo ligam pelo horário da cópia', () => {
  const voice = message('voz-1', '🎤 Mensagem de voz (0:12)', 0, {
    sender: 'Renato',
    conversation: 'Renato',
    attachmentKind: 'audio',
  });
  const doc = message('doc-1', '📄 Contrato.pdf', 1, {
    sender: 'Renato',
    conversation: 'Renato',
    attachmentKind: 'document',
  });
  const ptt = media('ptt', 'PTT-20261114-WA0050.opus', 'audio', -120, {
    preservedAt: BASE + 0.5 * MIN,
  });
  const pdf = media('pdf', 'Contrato.pdf', 'document', -200, {
    preservedAt: BASE + 1.2 * MIN,
  });
  const links = linkMessagesToMedia([voice, doc], [ptt, pdf]);
  assert.equal(links.mediaByMessage.get('voz-1'), 'ptt');
  assert.equal(links.mediaByMessage.get('doc-1'), 'pdf');
});

test('vídeo sem messageId não liga com vídeo desligado', () => {
  const card = message('vid-1', '🎥 Vídeo', 0, { attachmentKind: 'video' });
  const file = media('vfile', 'VID-20261001-WA0001.mp4', 'video', -5 * 24 * 60, {
    preservedAt: BASE + 2 * MIN,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.has('vid-1'), false);
});

test('messageId de vídeo antigo ainda indexa no mapa mas o cartão não usa (vídeo desligado)', () => {
  const bizOutgoing = message('biz-out', 'Vídeo', 0, {
    packageName: 'com.whatsapp.w4b',
    conversation: 'Flávio',
    sender: 'Flávio',
    outgoing: true,
    attachmentKind: 'video',
  });
  const personalIn = message('pers-in', '🎥 Vídeo', 0.1, {
    packageName: 'com.whatsapp',
    conversation: 'Empresa',
    sender: 'Empresa',
    outgoing: false,
    attachmentKind: 'video',
  });
  const bizSentFile = media('f-biz', 'VID-20261114-WA0001.mp4', 'video', 0, {
    sourcePackage: 'com.whatsapp.w4b',
    origin: 'sent',
    sizeBytes: 500_000,
    messageId: 'biz-out',
  });
  const personalRecFile = media('f-pers', 'VID-20261114-WA0001.mp4', 'video', 0.2, {
    sourcePackage: 'com.whatsapp',
    origin: 'received',
    sizeBytes: 500_000,
    messageId: 'pers-in',
  });

  const links = linkMessagesToMedia([bizOutgoing, personalIn], [bizSentFile, personalRecFile]);
  // Ligação nativa por messageId permanece no índice; a UI ignora kind video.
  assert.equal(links.mediaByMessage.get('biz-out'), 'f-biz');
  assert.equal(links.mediaByMessage.get('pers-in'), 'f-pers');
  assert.equal(messageMediaKind(bizOutgoing.message, 'video'), null);
});

test('Business grupo: Enviou uma foto liga por messageId (carimbo nativo pós-#54)', () => {
  const card = message('grp-foto', '📷 Enviou uma foto', 0, {
    conversation: 'Sapato de futebol brasileiro grupo vip Grupo 1',
    sender: 'Moira Younan (Vendedor chines)',
    packageName: 'com.whatsapp.w4b',
    attachmentKind: 'image',
  });
  const file = media('img-grp', 'IMG-20261114-WA0042.jpg', 'image', 0.2, {
    sourcePackage: 'com.whatsapp.w4b',
    origin: 'received',
    messageId: 'grp-foto',
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.get('grp-foto'), 'img-grp');
});

test('foto que o nativo não ligou fica sem dono, mesmo perto do aviso', () => {
  const card = message('grp-foto-2', '📷 Enviou uma foto', 0, {
    conversation: 'Sapato de futebol brasileiro grupo vip Grupo 1',
    sender: 'Moira Younan (Vendedor chines)',
    packageName: 'com.whatsapp.w4b',
    attachmentKind: 'image',
  });
  const file = media('img-near', 'IMG-20261114-WA0043.jpg', 'image', 0.5, {
    sourcePackage: 'com.whatsapp.w4b',
    origin: 'received',
    preservedAt: BASE + 1 * MIN,
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.has('grp-foto-2'), false);
  assert.equal(links.senderByMedia.has('img-near'), false);
});

test('diagnóstico 1222: figurinha 70e209acc7bc não abre IMG-20261221-WA0137.jpg', () => {
  const noticeAt = new Date(2026, 11, 22, 12, 30, 6).getTime();
  const card = message('70e209acc7bc', '💟 Enviou uma figurinha', 0, {
    packageName: WHATSAPP_BUSINESS_PACKAGE,
    conversation: 'JETFLIX',
    sender: 'JETFLIX',
    attachmentKind: 'image',
    receivedAt: noticeAt,
  });
  const file = media('wa0137', 'IMG-20261221-WA0137.jpg', 'image', 0, {
    sourcePackage: WHATSAPP_BUSINESS_PACKAGE,
    messageId: '70e209acc7bc',
    moment: noticeAt,
    fileModifiedAt: noticeAt,
    preservedAt: noticeAt,
  });
  assert.equal(messageMediaKind(card.message, card.attachmentKind), null);
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.has('70e209acc7bc'), false);
});

test('diagnóstico 1222: cartão 865d83015639 não fica com WA0024 das 10:42:39', () => {
  const noticeAt = new Date(2026, 11, 22, 12, 13, 58).getTime();
  const fileAt = new Date(2026, 11, 22, 10, 42, 39).getTime();
  const card = message('865d83015639', '📷 https://407131796.x.yupoo.com/categories/3133788', 0, {
    packageName: WHATSAPP_PACKAGE,
    conversation: 'Gavea Ltda',
    sender: 'Gavea Ltda',
    attachmentKind: 'image',
    receivedAt: noticeAt,
  });
  const file = media('wa0024', 'IMG-20261222-WA0024.jpg', 'image', 0, {
    sourcePackage: WHATSAPP_PACKAGE,
    messageId: '865d83015639',
    sizeBytes: 1_600_000,
    moment: noticeAt,
    fileModifiedAt: fileAt,
    preservedAt: noticeAt,
    sourcePath: '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261222-WA0024.jpg',
  });
  const links = linkMessagesToMedia([card], [file]);
  assert.equal(links.mediaByMessage.has('865d83015639'), false);
  const merged = mergeLinks([card], [file], {
    mediaByMessage: { '865d83015639': 'wa0024' },
    media: {
      wa0024: {
        ...file,
        sender: {
          messageId: '865d83015639',
          sender: 'Gavea Ltda',
          conversation: 'Gavea Ltda',
          packageName: WHATSAPP_PACKAGE,
          receivedAt: noticeAt,
          exact: true,
        },
      },
    },
  });
  assert.equal(merged.mediaByMessage.has('865d83015639'), false);
});

test('diagnóstico 1222: WA0024 não fica em quatro cartões', () => {
  const fileAt = new Date(2026, 11, 22, 10, 42, 39).getTime();
  const path =
    '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261222-WA0024.jpg';
  const cards = [
    message('865d83015639', '📷 https://407131796.x.yupoo.com/categories/3133788', 0, {
      packageName: WHATSAPP_PACKAGE,
      attachmentKind: 'image',
      receivedAt: new Date(2026, 11, 22, 12, 13, 58).getTime(),
    }),
    message('36ccf7418992', '📷 Enviou 2 fotos', 0, {
      packageName: WHATSAPP_BUSINESS_PACKAGE,
      attachmentKind: 'image',
      receivedAt: new Date(2026, 11, 22, 12, 46, 27).getTime(),
    }),
    message('8e1098952411', 'Você gosta de viajar? Você gosta de economizar?', 0, {
      packageName: WHATSAPP_BUSINESS_PACKAGE,
      attachmentKind: 'image',
      receivedAt: new Date(2026, 11, 22, 13, 0, 4).getTime(),
    }),
    message('48c67ba7f362', 'Às 19h abrimos as assinaturas. 🚀', 0, {
      packageName: WHATSAPP_BUSINESS_PACKAGE,
      attachmentKind: 'image',
      receivedAt: new Date(2026, 11, 22, 13, 1, 8).getTime(),
    }),
  ];
  const files = cards.map((card, index) =>
    media(`wa0024-${index}`, 'IMG-20261222-WA0024.jpg', 'image', 0, {
      sourcePackage: WHATSAPP_PACKAGE,
      messageId: card.id,
      sizeBytes: 1_600_000,
      moment: card.receivedAt,
      fileModifiedAt: fileAt,
      preservedAt: card.receivedAt,
      sourcePath: path,
    }),
  );
  const links = linkMessagesToMedia(cards, files);
  const opened = cards.filter((card) => links.mediaByMessage.has(card.id));
  assert.equal(opened.length, 0);
});

test('um JPEG na janela fica com um cartão só', () => {
  const noticeAt = new Date(2026, 11, 22, 12, 13, 58).getTime();
  const fileAt = new Date(2026, 11, 22, 12, 13, 59).getTime();
  const path =
    '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261222-WA0038.jpg';
  const first = message('cb5d6e37355b', '📷 Enviou 4 fotos', 0, {
    packageName: WHATSAPP_BUSINESS_PACKAGE,
    attachmentKind: 'image',
    receivedAt: new Date(2026, 11, 22, 12, 13, 29).getTime(),
  });
  const second = message('42b3d49422fb', '📷 https://407131796.x.yupoo.com/categories/3133788', 0, {
    packageName: WHATSAPP_PACKAGE,
    attachmentKind: 'image',
    receivedAt: new Date(2026, 11, 22, 12, 14, 4).getTime(),
  });
  const files = [first, second].map((card, index) =>
    media(`wa0038-${index}`, 'IMG-20261222-WA0038.jpg', 'image', 0, {
      sourcePackage: WHATSAPP_PACKAGE,
      messageId: card.id,
      sizeBytes: 68_200,
      moment: noticeAt,
      fileModifiedAt: fileAt,
      preservedAt: card.receivedAt,
      sourcePath: path,
    }),
  );
  const links = linkMessagesToMedia([first, second], files);
  const opened = [first, second].filter((card) => links.mediaByMessage.has(card.id));
  assert.equal(opened.length, 1);
});

test('foto trocada numa versão antiga sai do contato errado e vai para o certo', () => {
  const wrong = message('grupo-a', '📷 Enviou uma foto', 0, { conversation: 'Republica', sender: 'Marcos' });
  const right = message('grupo-b', '📷 Enviou uma foto', 5.5, { conversation: 'Futebol', sender: 'Carlos' });
  const file = media('foto', 'IMG-20261114-WA0103.jpg', 'image', 5.5);
  const before = mergeLinks([wrong, right], [{ ...file, messageId: 'grupo-a', exactLink: true }], {
    mediaByMessage: {},
    media: {},
  });
  assert.equal(before.stored.mediaByMessage['grupo-a'], 'foto');

  const fixed = mergeLinks([wrong, right], [{ ...file, messageId: 'grupo-b' }], before.stored);
  assert.equal(fixed.mediaByMessage.has('grupo-a'), false);
  assert.equal(fixed.mediaByMessage.get('grupo-b'), 'foto');
  assert.equal(fixed.senderByMedia.get('foto')?.sender, 'Carlos');

  const unknown = mergeLinks([wrong, right], [file], before.stored);
  assert.equal(unknown.mediaByMessage.size, 0);
  assert.equal(unknown.senderByMedia.has('foto'), false);
});

test('vínculo antigo de foto que já saiu do aparelho só fica se o horário combinar', () => {
  const card = message('m', '📷 Enviou uma foto', 0);
  const stored = (minutes: number) => ({
    mediaByMessage: { m: 'foto' },
    media: {
      foto: {
        ...media('foto', 'IMG-20261114-WA0001.jpg', 'image', minutes),
        sender: {
          messageId: 'm', sender: 'Ana', conversation: 'Ana', packageName: 'com.whatsapp', receivedAt: BASE, exact: true,
        },
      },
    },
  });
  assert.equal(mergeLinks([card], [], stored(0.5)).mediaByMessage.get('m'), 'foto');
  const late = mergeLinks([card], [], stored(55));
  assert.equal(late.mediaByMessage.has('m'), false);
  assert.equal(late.senderByMedia.has('foto'), false);
});

test('mensagem recebida com o celular offline liga pela hora em que o aviso apareceu', () => {
  const card = message('m', '📷 Enviou uma foto', 0, { seenAt: BASE + 45 * MIN });
  const links = linkMessagesToMedia([card], [media('foto', 'IMG-20261114-WA0001.jpg', 'image', 45, { messageId: 'm' })]);
  assert.equal(links.mediaByMessage.get('m'), 'foto');
});

test('foto atrasada que o nativo ligou pelo número aparece no cartão mesmo horas depois', () => {
  const card = message('m', '📷 Enviou uma foto', 0);
  const late = media('foto', 'IMG-20261114-WA0100.jpg', 'image', 300, { messageId: 'm', exactLink: true });
  const first = mergeLinks([card], [late], { mediaByMessage: {}, media: {} });
  assert.equal(first.mediaByMessage.get('m'), 'foto');
  assert.equal(mergeLinks([card], [], first.stored).mediaByMessage.get('m'), 'foto');
});
