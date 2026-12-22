package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationVideoTest {
  @Test
  fun `video no aviso e copiado e texto sem arquivo nao inventa`() {
    val withFile = clip(uri = "content://com.whatsapp.provider.media/item/7", mime = "video/mp4")
    assertTrue(NotificationVideo.shouldCopy(withFile))
    assertFalse(NotificationAudio.shouldCopy(withFile))
    val video = NotificationVideo.incoming("com.whatsapp.w4b", "id-7", withFile)
    assertEquals(PreservedAudio.KIND_VIDEO, video?.kind)
    assertEquals("com.whatsapp.w4b", video?.packageName)

    val textOnly = clip(uri = "", mime = "")
    assertFalse(NotificationVideo.shouldCopy(textOnly))
    assertNull(NotificationVideo.incoming("com.whatsapp.w4b", "id", textOnly))
    assertTrue(NotificationVideo.isVideoNotice("📷 Enviou 4 vídeos"))
    assertTrue(NotificationVideo.isVideoNotice("Enviou um vídeo"))
    assertTrue(NotificationVideo.isVideoNotice("Vídeo • 0:12"))
    assertTrue(NotificationVideo.isVideoNotice("Vídeo (1:02:03)"))
    assertTrue(NotificationVideo.isVideoNotice("📷 Vídeo"))
    assertFalse(NotificationVideo.isVideoNotice("bom dia, manda o vídeo amanhã"))
    assertFalse(NotificationVideo.isVideoNotice("vídeo omitido"))
    assertFalse(NotificationVideo.isVideoNotice("📷 Foto"))
    assertFalse(NotificationVideo.isVideoNotice("📷 Enviou 4 fotos"))
    assertFalse(NotificationVideo.isImageNotice("💟 Enviou uma figurinha"))
    assertTrue(NotificationVideo.isStickerNotice("💟 Enviou uma figurinha"))
    assertTrue(NotificationVideo.isImageNotice("📷 Enviou uma foto"))
  }

  @Test
  fun `miniatura jpeg nao vira video`() {
    val thumb = clip(uri = "content://com.whatsapp/preview", mime = "image/jpeg")
    assertFalse(NotificationVideo.shouldCopy(thumb))
    assertFalse(NotificationVideo.isVideoAttachment(thumb.dataUri, thumb.mimeType))
  }

  @Test
  fun `quatro videos do mesmo aviso ficam com identidades diferentes`() {
    val first = NotificationVideo.incoming("com.whatsapp.w4b", "album", clip(uri = "content://com.whatsapp.w4b/item/1", mime = "video/mp4"))
    val second = NotificationVideo.incoming("com.whatsapp.w4b", "album", clip(uri = "content://com.whatsapp.w4b/item/2", mime = "video/mp4"))
    val third = NotificationVideo.incoming("com.whatsapp", "album", clip(uri = "content://com.whatsapp/item/2", mime = "video/mp4"))
    assertNotEquals(NotificationVideo.identity(first!!), NotificationVideo.identity(second!!))
    assertNotEquals(NotificationVideo.identity(second), NotificationVideo.identity(third!!))
    assertTrue(NotificationVideo.identity(first).startsWith("notification-video://com.whatsapp.w4b/album/"))
  }

  @Test
  fun `mantem o nome VID e gera outro quando o aviso nao traz`() {
    assertEquals(
      "VID-20261129-WA0004.mp4",
      NotificationVideo.fileNameFor(
        "VID-20261129-WA0004.mp4",
        "content://com.whatsapp.w4b/item/4",
        "video/mp4",
        1_700_000_000_000L,
      ),
    )
    val generated = NotificationVideo.fileNameFor(null, "content://com.whatsapp.w4b/item/4", "video/mp4", 1_700_000_000_000L)
    assertTrue(generated.startsWith("video-1700000000000-"))
    assertTrue(generated.endsWith(".mp4"))
  }

  @Test
  fun `atualizacao que tira o anexo nao pede outra copia`() {
    val first = clip(uri = "content://com.whatsapp.w4b/item/4", mime = "video/mp4")
    val replaced = first.copy(dataUri = "", mimeType = "")
    assertTrue(NotificationVideo.shouldCopy(first))
    assertFalse(NotificationVideo.shouldCopy(replaced))
    assertEquals("📷 Enviou 4 vídeos", replaced.message)
  }

  @Test
  fun `linha sem texto e com video nao e descartada`() {
    assertTrue(NotificationVideo.isVideoAttachment("content://com.whatsapp/item/9", "video/mp4"))
    assertFalse(NotificationVideo.isVideoAttachment("", "video/mp4"))
    assertFalse(NotificationVideo.isVideoAttachment("content://com.whatsapp/item/9", "image/jpeg"))
    val uriOnly = clip(uri = "content://com.whatsapp/item/9", mime = "image/jpeg").copy(message = "", uriOnly = true)
    assertNull(NotificationVideo.keepAfterRead(uriOnly, savedVideo = false))
    assertEquals("Vídeo", NotificationVideo.keepAfterRead(uriOnly, savedVideo = true)?.message)
    assertTrue(NotificationVideo.videoBytes(byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray()))
    assertTrue(NotificationVideo.imageBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
    assertFalse(NotificationVideo.imageBytes(byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray()))
  }

  private fun clip(uri: String, mime: String) = ParsedNotice(
    conversation = "Qualidade superior (Grupo 5 do Song)",
    sender = "Song",
    message = "📷 Enviou 4 vídeos",
    receivedAt = 1_700_000_000_000L,
    matchDeletionByTime = true,
    singleFallback = false,
    dataUri = uri,
    mimeType = mime,
  )
}
