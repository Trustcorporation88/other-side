import assert from 'node:assert/strict';
import { test } from 'node:test';

import { newestFirst } from '../lib/messageOrder.ts';

test('mensagens ficam da mais nova para a mais antiga pelo horário, não pela ordem de entrada', () => {
  const listed = newestFirst([
    { id: 'voz', receivedAt: 13 * 60 + 36 },
    { id: 'link', receivedAt: 13 * 60 + 40 },
    { id: 'video', receivedAt: 13 * 60 + 38 },
  ]);

  assert.deepEqual(
    listed.map((item) => item.id),
    ['link', 'video', 'voz'],
  );
});
