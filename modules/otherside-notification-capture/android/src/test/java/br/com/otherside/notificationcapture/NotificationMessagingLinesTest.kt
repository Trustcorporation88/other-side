package br.com.otherside.notificationcapture

import android.app.Notification
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationMessagingLinesTest {
  @Test
  fun `le o texto, o horario e o remetente de cada mensagem`() {
    val first = Bundle().apply {
      putCharSequence("text", "Combinado, eu envio.")
      putLong("time", 1_000L)
      putCharSequence("sender", "Ana")
    }
    val deleted = Bundle().apply {
      putCharSequence("text", "Mensagem apagada")
      putLong("time", 2_000L)
      putCharSequence("sender", "Ana")
    }
    val extras = Bundle().apply {
      putCharSequence(Notification.EXTRA_TITLE, "Ana")
      putCharSequence(Notification.EXTRA_TEXT, "Mensagem apagada")
      putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<android.os.Parcelable>(first, deleted))
    }

    val lines = NotificationContent.messagingLines(extras)

    assertEquals(2, lines.size)
    assertEquals("Combinado, eu envio.", lines[0].text)
    assertEquals(1_000L, lines[0].time)
    assertEquals("Ana", lines[0].sender)
    assertEquals("Mensagem apagada", lines[1].text)
    assertEquals(2_000L, lines[1].time)
  }

  @Test
  fun `a linha de voz guarda o anexo e a linha seguinte sem arquivo nao herda`() {
    val withAudio = Bundle().apply {
      putCharSequence("text", "Mensagem de voz (0:52)")
      putLong("time", 1_700_000_000_000L)
      putCharSequence("sender", "Alexandre Corretor")
      putParcelable("uri", Uri.parse("content://com.whatsapp.provider.media/item/52"))
      putString("type", "audio/ogg")
    }
    val withoutAudio = Bundle().apply {
      putCharSequence("text", "Mensagem de voz (0:28)")
      putLong("time", 1_700_000_060_000L)
      putCharSequence("sender", "Alexandre Corretor")
    }
    val extras = Bundle().apply {
      putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<android.os.Parcelable>(withAudio, withoutAudio))
    }

    val lines = NotificationContent.messagingLines(extras)
    val notices = NotificationContent.parse(
      postTime = 1_700_000_060_000L,
      title = "Alexandre Corretor",
      text = "Mensagem de voz (0:28)",
      bigText = "",
      lines = emptyList(),
      conversationTitle = "Alexandre Corretor",
      messaging = lines,
    )

    assertEquals(2, notices.size)
    assertTrue(NotificationAudio.shouldCopy(notices[0]))
    assertEquals("content://com.whatsapp.provider.media/item/52", notices[0].dataUri)
    assertEquals("audio/ogg", notices[0].mimeType)
    assertFalse(NotificationAudio.shouldCopy(notices[1]))

    val updated = notices[0].copy(dataUri = "", mimeType = "")
    assertFalse(NotificationAudio.shouldCopy(updated))
    assertEquals("Mensagem de voz (0:52)", updated.message)
  }
}
