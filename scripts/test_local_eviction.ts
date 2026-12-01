import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  EVICTION_WINDOW_MS,
  KEEP_RECENT_LOCAL_IMAGES,
  indexByNameAndSize,
  ledgerKey,
  localCopiesSafeToEvict,
  scopeLedgerToAccount,
  type LocalCopy,
  type RemoteFile,
} from '../lib/uploadIdentity.ts';

const DAY = 24 * 60 * 60 * 1000;
// Valores do Diagnóstico 1.0.32 (30/11/2026): foto em accounts/1001/.../Sent e o PDF reenviado.
const PHOTO_NAME = 'IMG-20261130-WA0100.jpg';
const PHOTO_SIZE = 87_834;
const PHOTO_AT = new Date(2026, 10, 30, 18, 59, 19).getTime();
const PDF_NAME = 'documento-2.pdf';
const PDF_SIZE = 55_489;
const PDF_AT = new Date(2026, 10, 30, 17, 45, 31).getTime();
// Três semanas depois: as duas cópias já passaram da janela de 7 dias.
const NOW = new Date(2026, 11, 21, 10, 0, 0).getTime();

function copy(partial: Partial<LocalCopy> & Pick<LocalCopy, 'id' | 'fileName' | 'sizeBytes'>): LocalCopy {
  return { kind: 'image', originalModifiedAt: PHOTO_AT, preservedAt: PHOTO_AT, ...partial };
}

function remote(id: string, name: string, size: number | null): RemoteFile {
  return { id, name, appId: undefined, parents: ['mes-2026-11'], isFolder: false, size, md5: null, createdTime: null };
}

/** Enche o índice com fotos mais novas, para a foto em teste sair das 300 que sempre ficam. */
function newerPhotos(): LocalCopy[] {
  const out: LocalCopy[] = [];
  for (let index = 0; index < KEEP_RECENT_LOCAL_IMAGES; index += 1) {
    out.push(
      copy({
        id: `nova-${index}`,
        fileName: `IMG-20261220-WA${String(index).padStart(4, '0')}.jpg`,
        sizeBytes: 1_000 + index,
        originalModifiedAt: NOW - 60_000 - index,
        preservedAt: NOW - 60_000 - index,
      }),
    );
  }
  return out;
}

const photo = copy({ id: 'foto-1001', fileName: PHOTO_NAME, sizeBytes: PHOTO_SIZE });
const pdf = copy({
  id: 'pdf-1745',
  fileName: PDF_NAME,
  sizeBytes: PDF_SIZE,
  kind: 'document',
  originalModifiedAt: PDF_AT,
  preservedAt: PDF_AT,
});
const items = [...newerPhotos(), photo, pdf];
// Registro deixado pela conta Google anterior: diz que os dois arquivos já subiram.
const staleRecord = {
  [photo.id]: 'drive-conta-antiga-foto',
  [ledgerKey(PHOTO_NAME, PHOTO_SIZE)]: 'drive-conta-antiga-foto',
  [pdf.id]: 'drive-conta-antiga-pdf',
  [ledgerKey(PDF_NAME, PDF_SIZE)]: 'drive-conta-antiga-pdf',
};

function ids(list: readonly LocalCopy[]): string[] {
  return list.map((item) => item.id).sort();
}

test('registro diz que subiu mas o Drive atual não tem o arquivo: a cópia local fica', () => {
  const driveIndex = indexByNameAndSize([]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, staleRecord, driveIndex, NOW)), []);
});

test('arquivo apagado no Drive (outro arquivo na listagem, este não): a cópia local fica', () => {
  const driveIndex = indexByNameAndSize([remote('drive-outro', 'IMG-20261130-WA0120.jpg', 96_754)]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, staleRecord, driveIndex, NOW)), []);
});

test('mesmo nome com outro tamanho no Drive não confirma a cópia', () => {
  const driveIndex = indexByNameAndSize([
    remote('drive-conta-antiga-foto', PHOTO_NAME, PHOTO_SIZE - 1),
    remote('drive-conta-antiga-pdf', PDF_NAME, null),
  ]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, staleRecord, driveIndex, NOW)), []);
});

test('registro aponta para um id que não está na listagem: a cópia local fica', () => {
  // Há um arquivo igual no Drive, mas o id guardado é de outro. Abrir depois falharia.
  const driveIndex = indexByNameAndSize([
    remote('drive-conta-nova-foto', PHOTO_NAME, PHOTO_SIZE),
    remote('drive-conta-nova-pdf', PDF_NAME, PDF_SIZE),
  ]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, staleRecord, driveIndex, NOW)), []);
});

test('confirmado na listagem do Drive, com o id do registro: a cópia antiga pode sair', () => {
  const record = {
    [photo.id]: 'drive-foto',
    [ledgerKey(PHOTO_NAME, PHOTO_SIZE)]: 'drive-foto',
    [ledgerKey(PDF_NAME, PDF_SIZE)]: 'drive-pdf',
  };
  const driveIndex = indexByNameAndSize([
    remote('drive-foto', PHOTO_NAME, PHOTO_SIZE),
    remote('drive-pdf', PDF_NAME, PDF_SIZE),
  ]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, record, driveIndex, NOW)), ['foto-1001', 'pdf-1745']);
});

test('sem registro local não apaga, mesmo com o arquivo no Drive', () => {
  const driveIndex = indexByNameAndSize([remote('drive-foto', PHOTO_NAME, PHOTO_SIZE)]);
  assert.deepEqual(ids(localCopiesSafeToEvict(items, {}, driveIndex, NOW)), []);
});

test('áudio, cópia recente e as 300 fotos mais novas continuam no aparelho', () => {
  const audio = copy({ id: 'audio', fileName: 'PTT-20261130-WA0007.opus', sizeBytes: 398_298, kind: 'audio' });
  const recentPdf = copy({
    id: 'pdf-recente',
    fileName: 'boleto.pdf',
    sizeBytes: 12_345,
    kind: 'document',
    originalModifiedAt: NOW - EVICTION_WINDOW_MS + 60_000,
    preservedAt: NOW - EVICTION_WINDOW_MS + 60_000,
  });
  const record = {
    [audio.id]: 'drive-audio',
    [recentPdf.id]: 'drive-boleto',
    [photo.id]: 'drive-foto',
  };
  const driveIndex = indexByNameAndSize([
    remote('drive-audio', audio.fileName, audio.sizeBytes),
    remote('drive-boleto', recentPdf.fileName, recentPdf.sizeBytes),
    remote('drive-foto', PHOTO_NAME, PHOTO_SIZE),
  ]);
  // Só a foto de três semanas, e só porque há 300 mais novas que ela.
  assert.deepEqual(ids(localCopiesSafeToEvict([...items, audio, recentPdf], record, driveIndex, NOW)), ['foto-1001']);
  // Com menos de 300 fotos no índice, nem ela sai.
  assert.deepEqual(ids(localCopiesSafeToEvict([photo, audio, recentPdf], record, driveIndex, NOW)), []);
  assert.equal(NOW - PHOTO_AT > 20 * DAY, true);
});

test('trocar de conta Google zera o registro do que já subiu', () => {
  const scoped = scopeLedgerToAccount({ ...staleRecord }, 'conta-antiga', 'conta-nova');
  assert.equal(scoped.reset, true);
  assert.deepEqual(scoped.record, {});
  assert.equal(scoped.owner, 'conta-nova');
});

test('a mesma conta mantém o registro', () => {
  const scoped = scopeLedgerToAccount({ ...staleRecord }, 'conta-nova', 'conta-nova');
  assert.equal(scoped.reset, false);
  assert.deepEqual(scoped.record, staleRecord);
  assert.equal(scoped.owner, 'conta-nova');
});

test('registro antigo, sem dono gravado, passa a ser da conta atual sem perder nada', () => {
  const scoped = scopeLedgerToAccount({ ...staleRecord }, null, 'conta-nova');
  assert.equal(scoped.reset, false);
  assert.deepEqual(scoped.record, staleRecord);
  assert.equal(scoped.owner, 'conta-nova');
});

test('sem conta conectada o registro e o dono não mudam', () => {
  const scoped = scopeLedgerToAccount({ ...staleRecord }, 'conta-antiga', null);
  assert.equal(scoped.reset, false);
  assert.deepEqual(scoped.record, staleRecord);
  assert.equal(scoped.owner, 'conta-antiga');
});
