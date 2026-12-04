import assert from 'node:assert/strict';
import test from 'node:test';

import { formatNotificationTime } from '../lib/notificationTime.ts';

test('mesmo dia mostra só a hora', () => {
  const now = new Date(2026, 11, 4, 21, 1, 0);
  const stamp = new Date(2026, 11, 4, 3, 19, 0).getTime();
  assert.equal(formatNotificationTime(stamp, now), '03:19');
});

test('ontem mostra Ontem e a hora', () => {
  const now = new Date(2026, 11, 4, 21, 1, 0);
  const stamp = new Date(2026, 11, 3, 23, 52, 0).getTime();
  assert.equal(formatNotificationTime(stamp, now), 'Ontem 23:52');
});

test('mais antigo mostra dia e hora', () => {
  const now = new Date(2026, 11, 4, 21, 1, 0);
  const stamp = new Date(2026, 11, 1, 12, 0, 0).getTime();
  assert.equal(formatNotificationTime(stamp, now), '01/12 12:00');
});