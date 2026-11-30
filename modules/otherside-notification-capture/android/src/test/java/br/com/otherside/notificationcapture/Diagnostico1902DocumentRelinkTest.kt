package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Valores literais do Diagnóstico 1.0.32 (`diagnostico-1902.md` linha 383):
 * aviso 19:01 reenvia documento-2.pdf; ficheiro no disco continua com mtime 17:45;
 * seek dizia accepts=true mas o cartão ficava document_not_downloaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Diagnostico1902DocumentRelinkTest {
  private val noticeAt1901 = 1_796_076_113_953L // 2026-11-30 19:01:53.953 -0300
  private val fileAt1745 = 1_796_071_531_146L // 2026-11-30 17:45:31.146 -0300
  private val size = 55_489L
  private val accountsPath =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/" +
      "Media/WhatsApp Documents/Private/documento-2.pdf"

  @Test
  fun `1902 decideHit aceita nome exacto mesmo 76 min mais antigo`() {
    val decision = NoticeDocumentMatch.decideHit(
      noticeFileName = "documento-2.pdf",
      hitName = "documento-2.pdf",
      hitMoment = fileAt1745,
      noticeReceivedAt = noticeAt1901,
      sameAccount = true,
    )
    assertTrue(decision.accepts)
    assertEquals("ok", decision.reason)
    // Stem solto fora da janela continua rejeitado.
    assertFalse(
      NoticeDocumentMatch.decideHit(
        noticeFileName = "documento.pdf",
        hitName = "documento-2.pdf",
        hitMoment = fileAt1745,
        noticeReceivedAt = noticeAt1901,
        sameAccount = true,
      ).accepts,
    )
  }

  @Test
  fun `1902 reenvio liga cartao w4b a pdf ja no indice como pessoal accounts`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    val earlierId = "9e269216bd2c-earlier"
    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "doc-1745",
          sourceKey = "$accountsPath|$size",
          fileName = "documento-2.pdf",
          localPath = "/tmp/documento-2.pdf",
          sizeBytes = size,
          sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_RECEIVED,
          originalModifiedAt = fileAt1745,
          preservedAt = fileAt1745 + 1_000,
          kind = PreservedAudio.KIND_DOCUMENT,
          messageId = earlierId,
        ),
      ),
    )
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = earlierId,
          conversation = "FR 0223",
          sender = "FR 0223",
          message = "📄 documento-2.pdf",
          receivedAt = fileAt1745 - 1_146,
          packageName = "com.whatsapp.w4b",
          isDemo = false,
          audioStatus = AudioAttachmentDiagnostics.SAVED,
          attachmentKind = PreservedAudio.KIND_DOCUMENT,
        ),
      ),
    )

    val laterId = "fdc2801c8ffa"
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = laterId,
          conversation = "FR 0223",
          sender = "FR 0223",
          message = "📄 documento-2.pdf (1 página)",
          receivedAt = noticeAt1901,
          packageName = "com.whatsapp.w4b",
          isDemo = false,
          audioStatus = NoticeDocumentMatch.STATUS_NOT_DOWNLOADED,
          attachmentKind = PreservedAudio.KIND_DOCUMENT,
        ),
      ),
    )

    val linked = WhatsAppAudioPreserver.linkDocumentNotice(
      context,
      NoticeDocumentMatch.Notice(
        packageName = "com.whatsapp.w4b",
        receivedAt = noticeAt1901,
        id = laterId,
        fileName = "documento-2.pdf",
      ),
    )
    assertTrue(linked)

    val status = OtherSideNotificationStore.getAll(context)
      .first { it.id == laterId }
      .audioStatus
    assertEquals(AudioAttachmentDiagnostics.SAVED, status)

    val byLater = PreservedAudioStore.getAll(context)
      .filter { it.kind == PreservedAudio.KIND_DOCUMENT && it.messageId == laterId }
    assertEquals(1, byLater.size)
    assertEquals("documento-2.pdf", byLater[0].fileName)

    // Cartão das 17:45 continua ligado — não roubámos o messageId.
    assertTrue(
      PreservedAudioStore.getAll(context).any {
        it.messageId == earlierId && it.fileName == "documento-2.pdf"
      },
    )
  }

  @Test
  fun `1902 indice com sourceKey duplicado ainda religa apos save falhar`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "orphan-doc",
          sourceKey = "$accountsPath|$size",
          fileName = "documento-2.pdf",
          localPath = "/tmp/documento-2-orphan.pdf",
          sizeBytes = size,
          sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_RECEIVED,
          originalModifiedAt = fileAt1745,
          preservedAt = fileAt1745,
          kind = PreservedAudio.KIND_DOCUMENT,
          messageId = "",
        ),
      ),
    )

    val noticeId = "fdc2801c8ffa-orphan"
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = noticeId,
          conversation = "FR 0223",
          sender = "FR 0223",
          message = "📄 documento-2.pdf",
          receivedAt = noticeAt1901,
          packageName = "com.whatsapp.w4b",
          isDemo = false,
          audioStatus = NoticeDocumentMatch.STATUS_NOT_DOWNLOADED,
          attachmentKind = PreservedAudio.KIND_DOCUMENT,
        ),
      ),
    )

    assertTrue(
      WhatsAppAudioPreserver.linkDocumentNotice(
        context,
        NoticeDocumentMatch.Notice(
          "com.whatsapp.w4b",
          noticeAt1901,
          noticeId,
          "documento-2.pdf",
        ),
      ),
    )
    assertEquals(
      AudioAttachmentDiagnostics.SAVED,
      OtherSideNotificationStore.getAll(context).first { it.id == noticeId }.audioStatus,
    )
    assertEquals(
      noticeId,
      PreservedAudioStore.find(context, "orphan-doc")?.messageId,
    )
  }
}
