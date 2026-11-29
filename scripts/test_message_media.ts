import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  documentNameFromMessage,
  linkMessagesToMedia,
  mediaKindOfMessage,
  mergeLinks,
  messageMediaKind,
  videosForMessage,
  senderLabel,
  type LinkMedia,
  type LinkMessage,
} from '../lib/messageMedia.ts';

const BASE = new Date(2026, 10, 14, 10, 0, 0).getTime();
const MIN = 60 * 1000;

function message(id: string, text: string, minutes: number, extra: Partial<LinkMessage> = {}): LinkMessage {
  return {
    id,
    conversation: extra.conversation ?? 'Ana',
    sender: extra.sender ?? 'Ana',
    message: text,
    receivedAt: BASE + minutes * MIN,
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
    moment: BASE + minutes * MIN,
    sizeBytes: extra.sizeBytes ?? 1000,
    sourcePackage: extra.sourcePackage ?? 'com.whatsapp',
    origin: extra.origin ?? 'received',
  };
}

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
  assert.equal(mediaKindOfMessage('📷 Enviou 4 vídeos'), 'video');
  assert.equal(mediaKindOfMessage('Enviou um vídeo'), 'video');
  assert.equal(mediaKindOfMessage('🎥 Vídeo (0:12)'), 'video');
  assert.equal(mediaKindOfMessage('Vídeo • 0:12'), 'video');
  assert.equal(mediaKindOfMessage('Vídeo (1:02:03)'), 'video');
  assert.equal(mediaKindOfMessage('📷 Vídeo'), 'video');
  assert.equal(mediaKindOfMessage('Bia: 📷 Enviou 4 vídeos'), 'video');
  assert.equal(mediaKindOfMessage('📷 Enviou 4 fotos'), 'image');
  assert.equal(mediaKindOfMessage('bom dia, manda o vídeo'), null);
  assert.equal(mediaKindOfMessage('vídeo omitido'), null);
  assert.equal(messageMediaKind('olha o jogo', 'video'), 'video');
  assert.equal(messageMediaKind('olha o jogo'), null);
  assert.equal(messageMediaKind('📷 Foto', 'video'), 'video');
  assert.equal(messageMediaKind('📷 Foto'), 'image');
});

test('lê o nome do documento no aviso', () => {
  assert.equal(documentNameFromMessage('📄 Contrato Final.pdf'), 'Contrato Final.pdf');
  assert.equal(documentNameFromMessage('📄 Relatório.pdf (3 páginas)'), 'Relatório.pdf');
  assert.equal(documentNameFromMessage('📄 Documento'), null);
});

test('liga cada mensagem ao arquivo mais próximo do mesmo tipo', () => {
  const links = linkMessagesToMedia(
    [message('m-foto', '📷 Foto', 0), message('m-audio', '🎤 Mensagem de voz (0:10)', 1, { sender: 'Caio', conversation: 'Caio' })],
    [
      media('img', 'IMG-20261114-WA0001.jpg', 'image', 0.2),
      media('aud', 'PTT-20261114-WA0002.opus', 'audio', 1.1),
      media('img-velha', 'IMG-20261114-WA0000.jpg', 'image', -40),
    ],
  );
  assert.equal(links.mediaByMessage.get('m-foto'), 'img');
  assert.equal(links.mediaByMessage.get('m-audio'), 'aud');
  assert.equal(links.senderByMedia.get('aud')?.sender, 'Caio');
  assert.equal(links.senderByMedia.has('img-velha'), false);
});

test('fotos seguidas de pessoas diferentes ficam na ordem de chegada', () => {
  const links = linkMessagesToMedia(
    [
      message('ana', '📷 Foto', 0, { sender: 'Ana', conversation: 'Ana' }),
      message('bia', '📷 Foto', 1, { sender: 'Bia', conversation: 'Bia' }),
    ],
    [media('primeira', 'IMG-20261114-WA0010.jpg', 'image', 0.9), media('segunda', 'IMG-20261114-WA0011.jpg', 'image', 1.2)],
  );
  assert.equal(links.mediaByMessage.get('ana'), 'primeira');
  assert.equal(links.mediaByMessage.get('bia'), 'segunda');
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

test('fotos repetidas do mesmo contato herdam o remetente da mensagem', () => {
  const links = linkMessagesToMedia(
    [message('ana', '📷 Foto', 0)],
    [
      media('f1', 'IMG-20261114-WA0001.jpg', 'image', 0.1),
      media('f2', 'IMG-20261114-WA0002.jpg', 'image', 0.3),
      media('longe', 'IMG-20261114-WA0003.jpg', 'image', 20),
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

test('enviou 4 vídeos liga cada arquivo copiado e não cruza de conta', () => {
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
      media('v3', 'VID-20261114-WA0003.mp4', 'video', 0.1, { sourcePackage: 'com.whatsapp.w4b' }),
      media('v4', 'video-abcd.mp4', 'video', 0.15, { sourcePackage: 'com.whatsapp.w4b' }),
      media('pessoal', 'VID-20261114-WA0009.mp4', 'video', 0, { sourcePackage: 'com.whatsapp' }),
      media('longe', 'VID-20261114-WA0010.mp4', 'video', 20, { sourcePackage: 'com.whatsapp.w4b' }),
    ],
  );
  assert.equal(links.mediaByMessage.get('grupo'), 'v1');
  const catalog = new Map(
    ['v1', 'v2', 'v3', 'v4', 'pessoal', 'longe'].map((id) => [id, { kind: 'video', moment: 0 }]),
  );
  catalog.set('v2', { kind: 'video', moment: 1 });
  catalog.set('v3', { kind: 'video', moment: 2 });
  catalog.set('v4', { kind: 'video', moment: 3 });
  assert.deepEqual(videosForMessage('grupo', links.senderByMedia, catalog), ['v1', 'v2', 'v3', 'v4']);
  assert.equal(links.senderByMedia.has('pessoal'), false);
  assert.equal(links.senderByMedia.has('longe'), false);
});

test('aviso só com o texto não ganha vídeo inventado', () => {
  const links = linkMessagesToMedia(
    [message('so-texto', '📷 Enviou 4 vídeos', 0, { packageName: 'com.whatsapp.w4b' })],
    [media('foto', 'IMG-20261129-WA0001.jpg', 'image', 0, { sourcePackage: 'com.whatsapp.w4b' })],
  );
  assert.equal(links.mediaByMessage.has('so-texto'), false);
  assert.deepEqual(videosForMessage('so-texto', links.senderByMedia, new Map()), []);
});

test('legenda com anexo de vídeo liga o arquivo copiado', () => {
  const links = linkMessagesToMedia(
    [message('legenda', 'olha o jogo', 0, { packageName: 'com.whatsapp', attachmentKind: 'video' })],
    [media('clip', 'VID-20261114-WA0008.mp4', 'video', 0.1)],
  );
  assert.equal(links.mediaByMessage.get('legenda'), 'clip');
});

test('rótulo do remetente inclui o grupo só quando difere', () => {
  assert.equal(senderLabel({ sender: 'Ana', conversation: 'Ana' }), 'Ana');
  assert.equal(senderLabel({ sender: 'Ana', conversation: 'Família' }), 'Ana · Família');
});

test('cópia cortada trocada pela inteira mantém a ligação e o remetente', () => {
  const first = mergeLinks(
    [message('m', '📷 Foto', 0, { sender: 'Bruno', conversation: 'Grupo VIP' })],
    [media('cortada', 'IMG-20261114-WA0071.jpg', 'image', 0.1, { sizeBytes: 65536 })],
    { mediaByMessage: {}, media: {} },
  );
  assert.equal(first.stored.mediaByMessage.m, 'cortada');

  const later = mergeLinks([], [media('inteira', 'IMG-20261114-WA0071.jpg', 'image', 0.1, { sizeBytes: 250000 })], first.stored);
  assert.equal(later.mediaByMessage.get('m'), 'inteira');
  assert.equal(later.senderByMedia.get('inteira')?.sender, 'Bruno');
  assert.equal(later.mediaById.has('cortada'), false);
});

test('vídeo enviado liga no aviso de envio e o segundo entra na sequência', () => {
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
  const sentB = media('b', 'VID-B.mp4', 'video', 0.2, { origin: 'sent' });
  const received = media('c', 'VID-C.mp4', 'video', 0.1, { origin: 'received' });
  const links = linkMessagesToMedia([outgoing, incoming], [sentA, sentB, received]);
  const catalog = new Map([sentA, sentB, received].map((item) => [item.id, item]));
  assert.deepEqual(videosForMessage(outgoing.id, links.senderByMedia, catalog), ['a', 'b']);
  assert.equal(links.senderByMedia.get('c')?.messageId, incoming.id);
  assert.equal(links.mediaByMessage.get(incoming.id), 'c');
});
