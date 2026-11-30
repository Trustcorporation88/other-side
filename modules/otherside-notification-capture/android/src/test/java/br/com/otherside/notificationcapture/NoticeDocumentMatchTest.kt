package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeDocumentMatchTest {
  @Test
  fun `grupo com emoji e espaco no nome`() {
    assertEquals(
      "Boleto 11_2026.pdf",
      NoticeDocumentMatch.fileNameFromMessage("Luiz Gianelli: 📄 Boleto 11_2026.pdf"),
    )
    assertEquals(
      "Contrato Final.pdf",
      NoticeDocumentMatch.fileNameFromMessage("📄 Contrato Final.pdf"),
    )
    assertEquals(
      null,
      NoticeDocumentMatch.fileNameFromMessage("📄 Documento"),
    )
  }

  @Test
  fun `underscore e espaco normalizam iguais`() {
    assertTrue(
      NoticeDocumentMatch.namesMatch("Boleto 11_2026.pdf", "Boleto_11_2026.pdf"),
    )
    assertEquals("boleto 11 2026", NoticeDocumentMatch.normalizeName("Boleto 11_2026.pdf"))
    assertEquals("boleto 11 2026", NoticeDocumentMatch.normalizeName("Boleto_11_2026.PDF"))
  }

  @Test
  fun `status distingue nao baixado de nao encontrado`() {
    val at = 1_700_000_000_000L
    assertEquals(
      NoticeDocumentMatch.STATUS_NOT_DOWNLOADED,
      NoticeDocumentMatch.reason(true, true, at + 60_000L, at),
    )
    assertEquals(
      NoticeDocumentMatch.STATUS_NOT_FOUND,
      NoticeDocumentMatch.reason(
        true,
        true,
        at + NoticeDocumentMatch.LATER_AFTER_MS + 1,
        at,
      ),
    )
  }

  @Test
  fun `precisa buscar enquanto a janela nao fechou`() {
    val at = 1_700_000_000_000L
    assertTrue(
      NoticeDocumentMatch.needsLookup(
        AudioAttachmentDiagnostics.NOT_PROVIDED,
        true,
        at,
        at + 60_000L,
      ),
    )
    assertFalse(
      NoticeDocumentMatch.needsLookup(
        AudioAttachmentDiagnostics.SAVED,
        true,
        at,
        at + 60_000L,
      ),
    )
    assertFalse(
      NoticeDocumentMatch.needsLookup(
        NoticeDocumentMatch.STATUS_NOT_FOUND,
        true,
        at,
        at + 60_000L,
      ),
    )
  }
}
