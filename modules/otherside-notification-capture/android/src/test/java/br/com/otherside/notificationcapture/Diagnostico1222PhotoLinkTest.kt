package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

/**
 * Valores literais do Diagnóstico 1.0.37 de 22/12/2026 13:09.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Diagnostico1222PhotoLinkTest {
  private fun clock(day: Int, hour: Int, minute: Int, second: Int): Long {
    val calendar = Calendar.getInstance()
    calendar.set(2026, Calendar.DECEMBER, day, hour, minute, second)
    calendar.set(Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
  }

  private fun photo(
    id: String,
    fileName: String,
    fileAt: Long,
    rewrittenAt: Long,
    messageId: String,
    sourceKey: String,
    size: Long,
    pkg: String = "com.whatsapp",
  ) = PreservedAudio(
    id = id,
    sourceKey = sourceKey,
    fileName = fileName,
    localPath = "/tmp/$fileName",
    sizeBytes = size,
    sourcePackage = pkg,
    origin = PreservedAudio.ORIGIN_RECEIVED,
    originalModifiedAt = rewrittenAt,
    preservedAt = rewrittenAt,
    kind = PreservedAudio.KIND_IMAGE,
    messageId = messageId,
    fileModifiedAt = fileAt,
  )

  private fun card(
    id: String,
    message: String,
    receivedAt: Long,
    pkg: String,
  ) = CapturedNotification(
    id = id,
    conversation = "Diagnostico",
    sender = "Diagnostico",
    message = message,
    receivedAt = receivedAt,
    packageName = pkg,
    isDemo = false,
    audioStatus = AudioAttachmentDiagnostics.SAVED,
    attachmentKind = PreservedAudio.KIND_IMAGE,
  )

  @Test
  fun `figurinha 70e209acc7bc nao e imagem e nao busca WA0137`() {
    assertFalse(NotificationVideo.isImageNotice("💟 Enviou uma figurinha"))
    assertTrue(NotificationVideo.isStickerNotice("💟 Enviou uma figurinha"))

    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    val noticeAt = clock(22, 12, 30, 6)
    val noticeId = "70e209acc7bc"
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        card(noticeId, "💟 Enviou uma figurinha", noticeAt, "com.whatsapp.w4b"),
      ),
    )
    assertTrue(
      PreservedAudioStore.save(
        context,
        photo(
          id = "img-wa0137",
          fileName = "IMG-20261221-WA0137.jpg",
          fileAt = noticeAt,
          rewrittenAt = noticeAt,
          messageId = noticeId,
          sourceKey = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261221-WA0137.jpg|120000",
          size = 120_000L,
        ),
      ),
    )

    WhatsAppAudioPreserver.seekNoticeImages(
      context,
      listOf(NoticeImageMatch.Notice("com.whatsapp.w4b", noticeAt, noticeId)),
    )

    assertEquals("", PreservedAudioStore.find(context, "img-wa0137")?.messageId)
    assertTrue(
      PreservedAudioStore.getAll(context).none { it.messageId == noticeId },
    )
  }

  @Test
  fun `cartao 865d83015639 nao fica com WA0024 das 10h42`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    val noticeAt = clock(22, 12, 13, 58)
    val fileAt = clock(22, 10, 42, 39)
    val noticeId = "865d83015639"
    assertTrue(noticeAt - fileAt == 91L * 60L * 1000L + 19_000L)
    assertFalse(
      NoticeImageMatch.decideHit(fileAt, noticeAt, sameAccount = true).accepts,
    )

    assertTrue(
      OtherSideNotificationStore.save(
        context,
        card(
          noticeId,
          "📷 https://407131796.x.yupoo.com/categories/3133788",
          noticeAt,
          "com.whatsapp",
        ),
      ),
    )
    assertTrue(
      PreservedAudioStore.save(
        context,
        photo(
          id = "img-wa0024",
          fileName = "IMG-20261222-WA0024.jpg",
          fileAt = fileAt,
          rewrittenAt = noticeAt,
          messageId = noticeId,
          sourceKey = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261222-WA0024.jpg|1600000",
          size = 1_600_000L,
        ),
      ),
    )

    WhatsAppAudioPreserver.seekNoticeImages(
      context,
      listOf(NoticeImageMatch.Notice("com.whatsapp", noticeAt, noticeId)),
    )

    assertEquals("", PreservedAudioStore.find(context, "img-wa0024")?.messageId)
  }

  @Test
  fun `WA0024 nao permanece em quatro cartoes`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)

    val fileAt = clock(22, 10, 42, 39)
    val cards = listOf(
      Triple("865d83015639", clock(22, 12, 13, 58), "com.whatsapp"),
      Triple("36ccf7418992", clock(22, 12, 46, 27), "com.whatsapp.w4b"),
      Triple("8e1098952411", clock(22, 13, 0, 4), "com.whatsapp.w4b"),
      Triple("48c67ba7f362", clock(22, 13, 1, 8), "com.whatsapp.w4b"),
    )
    val baseKey =
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/IMG-20261222-WA0024.jpg|1600000"
    cards.forEachIndexed { index, (id, at, pkg) ->
      assertTrue(
        OtherSideNotificationStore.save(
          context,
          card(id, "📷 Enviou uma foto", at, pkg),
        ),
      )
      val key = if (index == 0) baseKey else "$baseKey|link|$id"
      assertTrue(
        PreservedAudioStore.save(
          context,
          photo(
            id = "img-wa0024-$index",
            fileName = "IMG-20261222-WA0024.jpg",
            fileAt = fileAt,
            rewrittenAt = at,
            messageId = id,
            sourceKey = key,
            size = 1_600_000L,
          ),
        ),
      )
    }

    WhatsAppAudioPreserver.unlinkInvalidImageLinks(context)

    val stillLinked = PreservedAudioStore.getAll(context).count {
      it.fileName == "IMG-20261222-WA0024.jpg" && it.messageId.isNotBlank()
    }
    assertEquals(0, stillLinked)
  }
}
