import assert from 'node:assert/strict';
import { test } from 'node:test';

import {
  normalizeWhatsAppPackage,
  presentWhatsAppAccounts,
  whatsappAccountLabel,
  WHATSAPP_BUSINESS_PACKAGE,
  WHATSAPP_PACKAGE,
} from '../lib/whatsappAccount.ts';
import {
  accountsCompatible,
  isPersonalMultiAccountPath,
  sourcePathFromSourceKey,
} from '../lib/messageMedia.ts';

test('pacote vazio ou pessoal vira WhatsApp', () => {
  assert.equal(normalizeWhatsAppPackage(undefined), WHATSAPP_PACKAGE);
  assert.equal(normalizeWhatsAppPackage(''), WHATSAPP_PACKAGE);
  assert.equal(normalizeWhatsAppPackage('com.whatsapp'), WHATSAPP_PACKAGE);
  assert.equal(whatsappAccountLabel('com.whatsapp'), 'WhatsApp');
});

test('WhatsApp Business fica separado', () => {
  assert.equal(normalizeWhatsAppPackage(WHATSAPP_BUSINESS_PACKAGE), WHATSAPP_BUSINESS_PACKAGE);
  assert.equal(whatsappAccountLabel(WHATSAPP_BUSINESS_PACKAGE), 'WhatsApp Business');
});

test('1748 accounts 1001: Business aviso com arquivo em com.whatsapp/accounts', () => {
  const accountsDoc =
    '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/' +
    'Media/WhatsApp Documents/Private/documento-2.pdf';
  const accountsPhoto =
    '/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/' +
    'Media/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg';
  const businessMedia =
    '/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images/x.jpg';
  assertTrue(isPersonalMultiAccountPath(accountsDoc));
  assertTrue(accountsCompatible(WHATSAPP_BUSINESS_PACKAGE, WHATSAPP_PACKAGE, accountsDoc));
  assertTrue(accountsCompatible(WHATSAPP_BUSINESS_PACKAGE, WHATSAPP_PACKAGE, accountsPhoto));
  assertFalse(accountsCompatible(WHATSAPP_PACKAGE, WHATSAPP_BUSINESS_PACKAGE, accountsDoc));
  assertFalse(accountsCompatible(WHATSAPP_BUSINESS_PACKAGE, WHATSAPP_PACKAGE, businessMedia));
  assert.equal(
    sourcePathFromSourceKey(`${accountsDoc}|55489`),
    accountsDoc,
  );
});

function assertTrue(value: boolean): void {
  if (!value) throw new Error('expected true');
}

function assertFalse(value: boolean): void {
  if (value) throw new Error('expected false');
}

test('lista só as contas que realmente têm mensagem', () => {
  assert.deepEqual(presentWhatsAppAccounts(['com.whatsapp', '', 'com.whatsapp']), [WHATSAPP_PACKAGE]);
  assert.deepEqual(presentWhatsAppAccounts(['com.whatsapp.w4b', 'com.whatsapp']), [
    WHATSAPP_PACKAGE,
    WHATSAPP_BUSINESS_PACKAGE,
  ]);
});
