package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Valores literais do Diagnóstico 1.0.31 (`diagnostico-1748.md`):
 * aviso w4b 17:45:41 "Enviou uma foto"; ficheiro em accounts/1001/.../Sent
 * IMG-20261130-WA0100.jpg no mesmo segundo.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Diagnostico1748PhotoRelinkTest {
  private val noticeAt = 1_796_071_541_000L // 2026-11-30 17:45:41.000 -0300
  private val fileAt = 1_796_071_541_973L // 2026-11-30 17:45:41.973 -0300
  private val size = 87_834L
  private val photoPath =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/" +
      "Media/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg"

  @Test
  fun `1748 foto w4b religa IMG-WA0100 Sent no indice pessoal`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "img-wa0100",
          sourceKey = "$photoPath|$size",
          fileName = "IMG-20261130-WA0100.jpg",
          localPath = "/tmp/IMG-20261130-WA0100.jpg",
          sizeBytes = size,
          sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_SENT,
          originalModifiedAt = fileAt,
          preservedAt = fileAt,
          kind = PreservedAudio.KIND_IMAGE,
          messageId = "",
        ),
      ),
    )

    val noticeId = "024d9b405613"
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = noticeId,
          conversation = "FR 0223",
          sender = "FR 0223",
          message = "📷 Enviou uma foto",
          receivedAt = noticeAt,
          packageName = "com.whatsapp.w4b",
          isDemo = false,
          audioStatus = AudioAttachmentDiagnostics.NOT_APPLICABLE,
          attachmentKind = PreservedAudio.KIND_IMAGE,
        ),
      ),
    )

    WhatsAppAudioPreserver.seekNoticeImages(
      context,
      listOf(NoticeImageMatch.Notice("com.whatsapp.w4b", noticeAt, noticeId)),
    )

    assertEquals(
      AudioAttachmentDiagnostics.SAVED,
      OtherSideNotificationStore.getAll(context).first { it.id == noticeId }.audioStatus,
    )
    assertEquals(
      noticeId,
      PreservedAudioStore.find(context, "img-wa0100")?.messageId,
    )
  }

  @Test
  fun `1748 decideHit e origin Sent na janela curta`() {
    assertTrue(
      WhatsAppAudioPreserver.accountsCompatible("com.whatsapp.w4b", path = photoPath),
    )
    val decision = NoticeImageMatch.decideHit(
      hitMoment = fileAt,
      noticeReceivedAt = noticeAt,
      sameAccount = true,
    )
    assertTrue(decision.accepts)
    assertEquals("ok", decision.reason)
    assertTrue(
      WhatsAppAudioPreserver.imageOriginAllowedForNotice(
        PreservedAudio.ORIGIN_SENT,
        fileAt,
        noticeAt,
      ),
    )
  }
}
