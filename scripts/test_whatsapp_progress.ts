import assert from 'node:assert/strict';
import { test } from 'node:test';

import { isWhatsAppProgressNotice, isWhatsAppProgressText } from '../lib/whatsappProgress.ts';

test('esconde o progresso do WhatsApp e deixa a mensagem da pessoa', () => {
  const hidden = [
    'Sending...',
    'Sending...',
    'Sending video to Amor',
    'Sending 2 videos to Amor',
    'Sending a video to Amor',
    'Enviando...',
    'Enviando 2 vídeos para Amor',
    'Enviando 1 de 2 vídeos para Amor',
    '🎥 Enviando vídeo para Amor...',
    'Enviando um vídeo para Amor...',
    'Downloading...',
    'Baixando vídeo',
    'Recebendo...',
    'Uploading...',
    'Transferindo mídia',
  ];
  for (const message of hidden) {
    assert.equal(isWhatsAppProgressText('WhatsApp', 'WhatsApp', 'WhatsApp', message), true, message);
    assert.equal(
      isWhatsAppProgressNotice({ conversation: 'WhatsApp', sender: 'WhatsApp', message }),
      true,
      message,
    );
  }
  assert.equal(isWhatsAppProgressText('WhatsApp Business', 'WhatsApp Business', 'Amor', 'Sending...'), true);
  assert.equal(isWhatsAppProgressText('João', 'João', 'Amor', 'Enviando 2 vídeos para Amor'), false);
  assert.equal(isWhatsAppProgressText('WhatsApp', 'WhatsApp', 'WhatsApp', 'Oi, Amor'), false);
  assert.equal(isWhatsAppProgressNotice({ conversation: 'Amor', sender: 'Amor', message: 'Vídeo' }), false);
  assert.equal(
    isWhatsAppProgressNotice({
      conversation: 'Amor',
      sender: 'Amor',
      message: 'bom dia',
      systemProgress: true,
    }),
    true,
  );
});