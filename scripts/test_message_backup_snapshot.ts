import assert from 'node:assert/strict';
import test from 'node:test';

import { mergeMessagesForDriveUpload } from '../lib/messageBackupSnapshot.ts';

test('snapshot do Drive inclui ativo e overflow sem duplicar id', () => {
  const merged = mergeMessagesForDriveUpload(
    [
      {
        id: 'a',
        conversation: 'Grupo',
        sender: 'Ana',
        message: 'nova',
        receivedAt: 100,
        packageName: 'com.whatsapp',
        isDemo: false,
        audioStatus: 'not_applicable',
      },
    ],
    [
      {
        id: 'b',
        conversation: 'Grupo',
        sender: 'Ana',
        message: 'overflow',
        receivedAt: 50,
        packageName: 'com.whatsapp',
        isDemo: false,
        audioStatus: 'not_applicable',
      },
      {
        id: 'a',
        conversation: 'Grupo',
        sender: 'Ana',
        message: 'antiga',
        receivedAt: 90,
        packageName: 'com.whatsapp',
        isDemo: false,
        audioStatus: 'not_applicable',
      },
    ],
  );

  assert.equal(merged.length, 2);
  assert.equal(merged[0].id, 'a');
  assert.equal(merged[0].message, 'nova');
  assert.equal(merged[1].id, 'b');
});