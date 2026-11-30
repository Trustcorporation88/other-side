import assert from 'node:assert/strict';
import { test } from 'node:test';

/**
 * O Diagnóstico nativo deve terminar com marcadores verificáveis.
 * Este teste documenta o contrato lido pelo UI / suporte.
 */
function isCompleteDiagnostic(text: string): { ok: boolean; sections: number | null } {
  const hasFim = /^== FIM ==$/m.test(text);
  const match = text.match(/^sections=(\d+)$/m);
  const sections = match ? Number(match[1]) : null;
  return { ok: hasFim && sections != null && sections >= 6, sections };
}

test('contrato do relatório completo exige FIM e sections>=6', () => {
  const sample = [
    'OtherSide Diagnóstico',
    '== Permissões ==',
    'section_ok=Permissões',
    '== Pastas candidatas ==',
    'section_ok=Pastas candidatas',
    '== MediaStore recente (WhatsApp / Business) ==',
    'section_ok=MediaStore recente (WhatsApp / Business)',
    '== Últimos avisos (~30) ==',
    'section_ok=Últimos avisos (~30)',
    '== FileObserver / recuperação ==',
    'section_ok=FileObserver / recuperação',
    '== Índice preservado ==',
    'section_ok=Índice preservado',
    '== FIM ==',
    'sections=6',
    'errors=0',
    'finalBytes=1234',
  ].join('\n');
  const result = isCompleteDiagnostic(sample);
  assert.equal(result.ok, true);
  assert.equal(result.sections, 6);
});

test('relatório truncado no meio de Images nao passa no contrato', () => {
  const truncated =
    'OtherSide Diagnóstico\n== Pastas candidatas ==\n  file=.../WhatsApp Images/Sent/IMG-20261107';
  assert.equal(isCompleteDiagnostic(truncated).ok, false);
});
