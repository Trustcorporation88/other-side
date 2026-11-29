package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticeVideoCopyTest {
  @Test
  fun `copia so o video baixado que combina com o aviso`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val at = 1_700_000_000_000L
    val personal = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261129-WA0001.mp4", at + 4_000)
    val old = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261120-WA0001.mp4", at - 3 * 60 * 60 * 1000)
    val sent = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-20261129-WA0009.mp4", at + 1_000)
    val business = video(context, "com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/VID-20261129-WA0002.mp4", at + 2_000)

    val copied = WhatsAppAudioPreserver.copyAssignedNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio")),
      listOf(personal, old, sent, business),
    )

    assertEquals(1, copied.size)
    assertEquals("VID-20261129-WA0001.mp4", copied[0].fileName)
    assertEquals("com.whatsapp", copied[0].sourcePackage)
    assertEquals(PreservedAudio.KIND_VIDEO, copied[0].kind)
    assertTrue(File(copied[0].localPath).isFile)
    assertEquals(copied[0].sizeBytes, File(copied[0].localPath).length())

    val again = WhatsAppAudioPreserver.copyAssignedNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at - 5 * 60 * 60 * 1000, "sem-arquivo")),
      listOf(personal, old, sent, business),
    )
    assertTrue(again.isEmpty())
    assertEquals(1, PreservedAudioStore.getAll(context).count { it.kind == PreservedAudio.KIND_VIDEO })
  }

  @Test
  fun `copia o video que chegou duas horas depois e ignora o que passou de seis`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val at = 1_700_000_000_000L
    val late = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-late.mp4", at + 2 * 60 * 60 * 1000)
    val tooLate = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-next.mp4", at + 7 * 60 * 60 * 1000)
    val sent = video(context, "com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-sent.mp4", at + 2 * 60 * 60 * 1000)

    val copied = WhatsAppAudioPreserver.copyAssignedNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio")),
      listOf(late, tooLate, sent),
      NoticeVideoMatch.LATER_AFTER_MS,
    )

    assertEquals(listOf("VID-late.mp4"), copied.map { it.fileName })
    assertEquals(at, copied.single().originalModifiedAt)
    assertEquals(1, PreservedAudioStore.getAll(context).count { it.kind == PreservedAudio.KIND_VIDEO })
  }

  @Test
  fun `sem permissao o cartao nao diz que o arquivo nao veio no aviso`() {
    val context = RuntimeEnvironment.getApplication()
    OtherSideNotificationStore.clear(context)
    val at = System.currentTimeMillis()
    OtherSideNotificationStore.save(
      context,
      CapturedNotification(
        id = "flavio",
        conversation = "FLÁVIO 0223",
        sender = "FLÁVIO 0223",
        message = "Enviou um vídeo (1:53)",
        receivedAt = at,
        packageName = "com.whatsapp",
        isDemo = false,
        audioStatus = AudioAttachmentDiagnostics.NOT_PROVIDED,
        attachmentKind = PreservedAudio.KIND_VIDEO,
      ),
    )

    WhatsAppAudioPreserver.seekNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio")),
    )
    assertEquals(
      NoticeVideoMatch.STATUS_NO_PERMISSION,
      OtherSideNotificationStore.getAll(context).single().audioStatus,
    )

    Shadows.shadowOf(context).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO)
    WhatsAppAudioPreserver.seekNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio")),
    )
    assertEquals(
      NoticeVideoMatch.STATUS_NOT_DOWNLOADED,
      OtherSideNotificationStore.getAll(context).single().audioStatus,
    )

    OtherSideNotificationStore.updateAudioStatus(context, "flavio", AudioAttachmentDiagnostics.SAVED)
    WhatsAppAudioPreserver.seekNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at - 7 * 60 * 60 * 1000, "flavio")),
    )
    assertEquals(AudioAttachmentDiagnostics.SAVED, OtherSideNotificationStore.getAll(context).single().audioStatus)
  }

  private fun video(context: android.content.Context, relative: String, modifiedAt: Long): File {
    val file = File(context.cacheDir, relative)
    file.parentFile?.mkdirs()
    file.writeBytes(ByteArray(32) { 7 })
    file.setLastModified(modifiedAt)
    return file
  }
}
