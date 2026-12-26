import assert from 'node:assert/strict';
import { mock, test } from 'node:test';

import { createRefreshQueue } from '../lib/refreshQueue.ts';

test('uma rajada de avisos vira uma atualização só', () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  let runs = 0;
  const queue = createRefreshQueue(() => (runs += 1));
  for (let index = 0; index < 300; index += 1) queue.request();
  mock.timers.tick(249);
  assert.equal(runs, 0);
  mock.timers.tick(1);
  assert.equal(runs, 1);
  mock.timers.reset();
});

test('atualização cara aumenta a pausa da próxima, com teto', () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  let clock = 0;
  let cost = 400;
  let runs = 0;
  const queue = createRefreshQueue(
    () => {
      runs += 1;
      clock += cost;
    },
    { now: () => clock },
  );
  queue.request();
  mock.timers.tick(250);
  queue.request();
  mock.timers.tick(1_599);
  assert.equal(runs, 1);
  cost = 60_000;
  mock.timers.tick(1);
  assert.equal(runs, 2);
  queue.request();
  mock.timers.tick(5_000);
  assert.equal(runs, 3);
  mock.timers.reset();
});

test('depois de rodar, a fila aceita novo pedido, e cancelar descarta o pendente', () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  let runs = 0;
  const queue = createRefreshQueue(() => (runs += 1), { now: () => 0 });
  queue.request();
  mock.timers.tick(250);
  queue.request();
  mock.timers.tick(250);
  assert.equal(runs, 2);
  queue.request();
  queue.cancel();
  mock.timers.tick(10_000);
  assert.equal(runs, 2);
  mock.timers.reset();
});

test('com a tela parada, a mensagem nova aparece na hora mesmo se a última atualização foi cara', () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  let clock = 0;
  let runs = 0;
  const queue = createRefreshQueue(
    () => {
      runs += 1;
      clock += 1_000;
    },
    { now: () => clock },
  );
  queue.request();
  mock.timers.tick(250);
  clock += 60_000;
  queue.request();
  mock.timers.tick(250);
  assert.equal(runs, 2);
  mock.timers.reset();
});
