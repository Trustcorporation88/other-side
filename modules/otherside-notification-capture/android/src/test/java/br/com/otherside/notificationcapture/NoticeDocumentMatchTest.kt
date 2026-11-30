package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
  fun `FR 0223 aviso com sufixo de pagina vira nome de arquivo`() {
    val notice = "📄 documento-2.pdf (1 página)"
    assertEquals("documento-2.pdf", NoticeDocumentMatch.fileNameFromMessage(notice))
    assertEquals(
      "documento-2.pdf",
      NoticeDocumentMatch.fileNameFromMessage("📄 documento-2.pdf (3 páginas)"),
    )
    assertEquals(
      "documento-2.pdf",
      NoticeDocumentMatch.fileNameFromMessage("📄 documento-2.pdf (1 page)"),
    )
    assertEquals(
      "documento-2.pdf",
      NoticeDocumentMatch.fileNameFromMessage("📄 documento-2.pdf (2 pages)"),
    )
  }

  @Test
  fun `diagnostico 1030 LRM antes de 1 pagina nao quebra o nome`() {
    // String exata do Diagnóstico 1.0.30 linha do aviso f5796c989b65 (U+200E).
    val fromDevice = "📄 documento-2.pdf (\u200E1 página)"
    assertEquals("documento-2.pdf", NoticeDocumentMatch.fileNameFromMessage(fromDevice))
    assertEquals(
      "documento-2.pdf",
      NoticeDocumentMatch.cleanFileName("documento-2.pdf (\u200E1 página)"),
    )
    assertEquals(
      "documento-2",
      NoticeDocumentMatch.normalizeName("documento-2.pdf (\u200E1 página)"),
    )
    assertEquals("pdf", NoticeDocumentMatch.extensionOf("documento-2.pdf (\u200E1 página)"))
    assertTrue(
      NoticeDocumentMatch.namesMatch("documento-2.pdf (\u200E1 página)", "documento-2.pdf"),
    )
    assertTrue(
      NoticeDocumentMatch.acceptsHit(
        noticeFileName = "documento-2.pdf (\u200E1 página)",
        hitName = "documento-2.pdf",
        hitMoment = 1_700_000_060_000L,
        noticeReceivedAt = 1_700_000_000_000L,
        sameAccount = true,
      ),
    )
    // Isolates / embeddings bidi também caem.
    for (mark in listOf("\u200F", "\u202A", "\u202B", "\u202C", "\u202D", "\u202E", "\u2066", "\u2067", "\u2068", "\u2069")) {
      assertEquals(
        "documento-2.pdf",
        NoticeDocumentMatch.fileNameFromMessage("📄 documento-2.pdf (${mark}1 página)"),
      )
    }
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
  fun `documento-2 nao perde o hifen e bate com copia entre parenteses`() {
    assertEquals("documento-2", NoticeDocumentMatch.normalizeName("documento-2.pdf"))
    assertEquals("documento-2", NoticeDocumentMatch.normalizeName("documento-2 (1).pdf"))
    assertTrue(NoticeDocumentMatch.namesMatch("documento-2.pdf", "documento-2 (1).pdf"))
    assertTrue(
      NoticeDocumentMatch.acceptsHit(
        noticeFileName = "documento-2.pdf",
        hitName = "documento-2 (1).pdf",
        hitMoment = 1_700_000_060_000L,
        noticeReceivedAt = 1_700_000_000_000L,
        sameAccount = true,
      ),
    )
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

  @Test
  fun `dedup ignora sufixo de pagina no mesmo PDF`() {
    val withPages = NotificationFingerprint.dedupKey(
      "com.whatsapp.w4b",
      "FR 0223",
      "FR 0223",
      "📄 documento-2.pdf (1 página)",
      1_700_000_000_000L,
    )
    val plain = NotificationFingerprint.dedupKey(
      "com.whatsapp.w4b",
      "FR 0223",
      "FR 0223",
      "📄 documento-2.pdf",
      1_700_000_100_000L,
    )
    assertEquals(withPages, plain)
    assertEquals(
      "📄 documento-2.pdf",
      NoticeDocumentMatch.messageForDedup("📄 documento-2.pdf (1 página)"),
    )
  }

  @Test
  fun `dois PDFs diferentes no mesmo chat nao colapsam`() {
    val first = NotificationFingerprint.dedupKey(
      "com.whatsapp.w4b",
      "FR 0223",
      "FR 0223",
      "📄 documento-2.pdf (1 página)",
      1L,
    )
    val second = NotificationFingerprint.dedupKey(
      "com.whatsapp.w4b",
      "FR 0223",
      "FR 0223",
      "📄 boleto.pdf (1 página)",
      1L,
    )
    assertNotEquals(first, second)
  }
}
