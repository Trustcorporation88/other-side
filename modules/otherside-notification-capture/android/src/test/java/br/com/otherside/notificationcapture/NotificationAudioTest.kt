package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAudioTest {
  @Test
  fun `mensagem de voz sem nome de arquivo ainda e copiada quando ha uri`() {
    val notice = voice(uri = "content://com.whatsapp.provider.media/item/52", mime = "")
    assertTrue(NotificationAudio.shouldCopy(notice))
    val audio = NotificationAudio.incoming("com.whatsapp", "id-52", notice)
    assertEquals("com.whatsapp", audio?.packageName)
    assertEquals(
      "voz-1700000000000.opus",
      NotificationAudio.fileNameFor(null, audio!!.uri, audio.mimeType, audio.receivedAt),
    )
  }

  @Test
  fun `texto so de voz sem uri nao inventa arquivo`() {
    assertFalse(NotificationAudio.shouldCopy(voice(uri = "", mime = "")))
    assertNull(NotificationAudio.incoming("com.whatsapp", "id", voice(uri = "  ", mime = "audio/ogg")))
  }

  @Test
  fun `mantem PTT e AUD quando o aviso traz o nome`() {
    assertEquals(
      "PTT-20261128-WA0003.opus",
      NotificationAudio.fileNameFor(
        null,
        "content://com.whatsapp.provider.media/PTT-20261128-WA0003.opus",
        "audio/ogg",
        1_700_000_000_000L,
      ),
    )
    assertEquals(
      "AUD-20261128-WA0004.opus",
      NotificationAudio.fileNameFor("AUD-20261128-WA0004.opus", "content://x/1", "", 1L),
    )
  }

  @Test
  fun `nao copia anexo que nao e audio`() {
    assertFalse(NotificationAudio.shouldCopy(voice(uri = "content://com.whatsapp/foto", mime = "image/jpeg")))
    assertTrue(NotificationAudio.shouldCopy(voice(uri = "content://com.whatsapp/voz", mime = "audio/ogg")))
  }

  @Test
  fun `whatsapp business fica na propria conta`() {
    val audio = NotificationAudio.incoming(
      "com.whatsapp.w4b",
      "id-b",
      voice(uri = "content://com.whatsapp.w4b/item/1", mime = "audio/ogg"),
    )
    assertEquals("com.whatsapp.w4b", audio?.packageName)
    assertEquals("notification-audio://com.whatsapp.w4b/id-b", audio?.let(NotificationAudio::identity))
  }

  @Test
  fun `atualizacao que tira o anexo nao pede outra copia`() {
    val first = voice(uri = "content://com.whatsapp/item/52", mime = "audio/ogg")
    val replaced = first.copy(dataUri = "", mimeType = "")
    assertTrue(NotificationAudio.shouldCopy(first))
    assertFalse(NotificationAudio.shouldCopy(replaced))
  }

  private fun voice(uri: String, mime: String) = ParsedNotice(
    conversation = "Alexandre Corretor",
    sender = "Alexandre Corretor",
    message = "Mensagem de voz (0:52)",
    receivedAt = 1_700_000_000_000L,
    matchDeletionByTime = true,
    singleFallback = false,
    dataUri = uri,
    mimeType = mime,
  )
}
