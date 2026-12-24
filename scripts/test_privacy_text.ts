import assert from 'node:assert/strict';
import { test } from 'node:test';

import { backupBadgeText, captureStorageText, privacyText, type PrivacyTopic } from '../lib/privacyText.ts';

const topics: PrivacyTopic[] = ['messages', 'audio', 'photo'];

test('com o Drive conectado, nenhuma tela diz que os dados ficam só no aparelho', () => {
  for (const topic of topics) {
    const { title, description } = privacyText(topic, true);
    assert.match(title, /Google Drive/);
    assert.match(description, /pasta OtherSide do seu Google Drive/);
    assert.doesNotMatch(`${title} ${description}`, /somente neste aparelho|não possui/i);
  }
  assert.match(captureStorageText(true), /Google Drive/);
  assert.match(backupBadgeText(true), /ligada/);
});

test('sem o Drive, a tela explica que o envio depende de conectar a conta', () => {
  for (const topic of topics) {
    const { title, description } = privacyText(topic, false);
    assert.equal(title, 'Guardado neste aparelho');
    assert.match(description, /Ajustes/);
  }
  assert.doesNotMatch(captureStorageText(false), /Drive/);
  assert.match(backupBadgeText(false), /nada é enviado/);
});
