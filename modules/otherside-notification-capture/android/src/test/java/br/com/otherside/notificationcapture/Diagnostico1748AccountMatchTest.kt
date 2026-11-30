package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Valores literais do Diagnóstico 1.0.31 (`diagnostico-1748.md`), gerado
 * 2026-11-30 17:47:44 -0300 no SM-S948B. Os dois cartões FR 0223 falhavam
 * apesar do #56 ter listado `accounts/1001`.
 */
class Diagnostico1748AccountMatchTest {
  // epoch ms de "2026-11-30 17:45:30.000 -0300" … (diagnóstico linhas 383–384, 186, 234)
  private val noticeDocAt = 1_796_071_530_000L
  private val fileDocAt = 1_796_071_531_146L
  private val noticePhotoAt = 1_796_071_541_000L
  private val filePhotoAt = 1_796_071_541_973L

  private val docPath =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/" +
      "Media/WhatsApp Documents/Private/documento-2.pdf"
  private val photoPath =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/" +
      "Media/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg"
  private val personalPrimaryDoc =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/" +
      "WhatsApp Documents/Private/_boleto.pdf"
  private val businessDoc =
    "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/" +
      "WhatsApp Documents/Private/contrato.pdf"

  @Test
  fun `1748 packageOf marca accounts 1001 como pessoal — nao business`() {
    assertEquals("com.whatsapp", WhatsAppAudioPreserver.packageOf(docPath))
    assertEquals("com.whatsapp", WhatsAppAudioPreserver.packageOf(photoPath))
    assertEquals(PreservedAudio.ORIGIN_SENT, WhatsAppAudioPreserver.originOf(photoPath))
    assertEquals(PreservedAudio.ORIGIN_RECEIVED, WhatsAppAudioPreserver.originOf(docPath))
    assertTrue(WhatsAppAudioPreserver.isPersonalMultiAccountPath(docPath))
    assertTrue(WhatsAppAudioPreserver.isPersonalMultiAccountPath(photoPath))
    assertFalse(WhatsAppAudioPreserver.isPersonalMultiAccountPath(personalPrimaryDoc))
  }

  @Test
  fun `1748 documento-2 w4b aceita hit em accounts 1001 Private`() {
    // Aviso id=9e269216bd2c pkg=w4b label=📄 documento-2.pdf status=document_not_downloaded
    // seek=no_hits — #56 listou o arquivo mas accountMatchesPath rejeitava antes do hit.
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = docPath),
    )
    assertTrue(
      NoticeDocumentMatch.acceptsHit(
        noticeFileName = "documento-2.pdf",
        hitName = "documento-2.pdf",
        hitMoment = fileDocAt,
        noticeReceivedAt = noticeDocAt,
        sameAccount = WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = docPath),
      ),
    )
    // Comparação estrita antiga (accountOf(w4b) != accountOf(com.whatsapp)): falharia.
    assertFalse(
      NoticeDocumentMatch.accountOf("com.whatsapp.w4b") ==
        NoticeDocumentMatch.accountOf(WhatsAppAudioPreserver.packageOf(docPath)),
    )
  }

  @Test
  fun `1748 documento w4b nao liga Media principal do pessoal`() {
    assertFalse(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = personalPrimaryDoc),
    )
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = businessDoc),
    )
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp", path = personalPrimaryDoc),
    )
  }

  @Test
  fun `1748 foto w4b Enviou uma foto liga IMG-WA0100 Sent no mesmo segundo`() {
    // Aviso id=024d9b405613 at=17:45:41 pkg=w4b status=not_applicable
    // Arquivo Sent/IMG-20261130-WA0100.jpg mtime=17:45:41.973 — seek só via imagens w4b antigas.
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = photoPath),
    )
    assertTrue(
      NoticeImageMatch.acceptsHit(
        hitMoment = filePhotoAt,
        noticeReceivedAt = noticePhotoAt,
        sameAccount = WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = photoPath),
      ),
    )
    assertTrue(
      WhatsAppAudioPreserver.imageOriginAllowedForNotice(
        PreservedAudio.ORIGIN_SENT,
        filePhotoAt,
        noticePhotoAt,
      ),
    )
    // Sent fora da janela curta continua bloqueado.
    assertFalse(
      WhatsAppAudioPreserver.imageOriginAllowedForNotice(
        PreservedAudio.ORIGIN_SENT,
        noticePhotoAt - NoticeImageMatch.BEFORE_MS - 1,
        noticePhotoAt,
      ),
    )
  }

  @Test
  fun `1748 sem path nao libera pacote pessoal inteiro para w4b`() {
    assertFalse(
      WhatsAppAudioPreserver.accountsCompatible(
        "com.whatsapp.w4b",
        path = "",
        filePackage = "com.whatsapp",
      ),
    )
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible(
        "com.whatsapp.w4b",
        path = photoPath,
        filePackage = "com.whatsapp",
      ),
    )
  }
}
