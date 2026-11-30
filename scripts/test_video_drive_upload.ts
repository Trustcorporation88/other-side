import assert from 'node:assert/strict';
import test from 'node:test';

import {
  driveUploadDestination,
  MAX_WHATSAPP_VIDEOS_PER_SYNC,
  selectWhatsAppVideosForSync,
  WHATSAPP_VIDEOS_DRIVE_FOLDER,
  whatsappVideoUploadAllowed,
} from '../lib/videoDriveUpload.ts';

test('pasta de vídeos no Drive é Vídeos sob OtherSide', () => {
  assert.equal(WHATSAPP_VIDEOS_DRIVE_FOLDER, 'Vídeos');
});

test('destino: fotos → galeria, vídeo → Vídeos, resto → WhatsApp/mês', () => {
  assert.equal(driveUploadDestination({ photos: true, video: false }), 'gallery-month');
  assert.equal(driveUploadDestination({ photos: false, video: true }), 'videos');
  assert.equal(driveUploadDestination({ photos: false, video: false }), 'whatsapp-month');
});

test('vídeo respeita Wi-Fi only como a galeria', () => {
  assert.equal(whatsappVideoUploadAllowed(true, false), false);
  assert.equal(whatsappVideoUploadAllowed(true, true), true);
  assert.equal(whatsappVideoUploadAllowed(false, false), true);
});

test('sync limita vídeos por rodada e retoma o restante depois', () => {
  assert.equal(MAX_WHATSAPP_VIDEOS_PER_SYNC, 4);
  const pending = ['a', 'b', 'c', 'd', 'e', 'f'];
  assert.deepEqual(selectWhatsAppVideosForSync(pending, MAX_WHATSAPP_VIDEOS_PER_SYNC), [
    'a',
    'b',
    'c',
    'd',
  ]);
  assert.deepEqual(selectWhatsAppVideosForSync(pending, 0), []);
  assert.deepEqual(selectWhatsAppVideosForSync(['only'], 4), ['only']);
});
