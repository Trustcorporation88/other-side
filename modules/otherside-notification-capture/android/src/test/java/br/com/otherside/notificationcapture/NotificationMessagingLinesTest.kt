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

  @Test
  fun `quatro videos entram e a linha seguinte sem arquivo nao herda nem inventa`() {
    val videos = (1..4).map { index ->
      Bundle().apply {
        putCharSequence("text", if (index == 4) "" else "📷 Enviou 4 vídeos")
        putLong("time", 1_700_000_000_000L + index)
        putCharSequence("sender", "Song")
        putParcelable("uri", Uri.parse("content://com.whatsapp.w4b.provider.media/item/$index"))
        putString("type", "video/mp4")
      }
    }
    val captionOnly = Bundle().apply {
      putCharSequence("text", "📷 Enviou 4 vídeos")
      putLong("time", 1_700_000_100_000L)
      putCharSequence("sender", "Song")
    }
    val parcels = Array<android.os.Parcelable>(videos.size + 1) { index ->
      if (index < videos.size) videos[index] else captionOnly
    }
    val extras = Bundle().apply {
      putParcelableArray(Notification.EXTRA_MESSAGES, parcels)
    }

    val notices = NotificationContent.parse(
      postTime = 1_700_000_100_000L,
      title = "Qualidade superior (Grupo 5 do Song)",
      text = "📷 Enviou 4 vídeos",
      bigText = "",
      lines = emptyList(),
      conversationTitle = "Qualidade superior (Grupo 5 do Song)",
      messaging = NotificationContent.messagingLines(extras),
    )

    assertEquals(5, notices.size)
    assertEquals(listOf(true, true, true, true, false), notices.map(NotificationVideo::shouldCopy))
    assertEquals("Vídeo", notices[3].message)
    assertEquals("content://com.whatsapp.w4b.provider.media/item/4", notices[3].dataUri)
    assertEquals("", notices[4].dataUri)
    assertFalse(NotificationAudio.shouldCopy(notices[0]))

    val updated = notices[0].copy(dataUri = "", mimeType = "")
    assertFalse(NotificationVideo.shouldCopy(updated))
    assertEquals("📷 Enviou 4 vídeos", updated.message)
  }

  @Test
  fun `uri sem tipo e miniatura jpeg nao somem antes de ler os bytes`() {
    val blank = Bundle().apply {
      putCharSequence("text", "\uFFFC")
      putLong("time", 1_700_000_000_000L)
      putCharSequence("sender", "Ana")
      putParcelable("uri", Uri.parse("content://com.whatsapp.provider.media/item/52"))
    }
    val thumb = Bundle().apply {
      putCharSequence("text", "")
      putLong("time", 1_700_000_000_100L)
      putCharSequence("sender", "Ana")
      putParcelable("uri", Uri.parse("content://com.whatsapp.provider.media/item/53"))
      putCharSequence("type", "image/jpeg")
    }
    val second = Bundle().apply {
      putCharSequence("text", "Enviou um vídeo")
      putLong("time", 1_700_000_000_200L)
      putCharSequence("sender", "Ana")
      putParcelable("uri", Uri.parse("content://com.whatsapp.provider.media/item/54"))
      putString("type", "image/jpeg")
      putParcelable("media", Uri.parse("content://com.whatsapp.provider.media/item/55"))
    }
    val extras = Bundle().apply {
      putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<android.os.Parcelable>(blank, thumb, second))
    }

    val notices = NotificationContent.parse(
      postTime = 1_700_000_000_200L,
      title = "Ana",
      text = "Enviou um vídeo",
      bigText = "",
      lines = emptyList(),
      conversationTitle = "Ana",
      messaging = NotificationContent.messagingLines(extras),
    )

    assertEquals(3, notices.size)
    assertEquals("", notices[0].message)
    assertTrue(notices[0].uriOnly)
    assertEquals("content://com.whatsapp.provider.media/item/52", notices[0].dataUri)
    assertEquals("", notices[0].mimeType)
    assertEquals("", notices[1].message)
    assertEquals("image/jpeg", notices[1].mimeType)
    assertFalse(NotificationVideo.shouldCopy(notices[1]))
    assertEquals("Enviou um vídeo", notices[2].message)
    assertEquals("content://com.whatsapp.provider.media/item/55", notices[2].extraVideoUris.single().first)
  }

  @Test
  fun `historico so empresta o video da mesma mensagem`() {
    val visible = Bundle().apply {
      putCharSequence("text", "Enviou um vídeo")
      putLong("time", 5_000L)
      putCharSequence("sender", "Ana")
    }
    val same = Bundle().apply {
      putCharSequence("text", "Enviou um vídeo")
      putLong("time", 5_000L)
      putCharSequence("sender", "Ana")
      putParcelable("uri", Uri.parse("content://com.whatsapp.w4b.provider.media/item/8"))
      putString("type", "video/mp4")
    }
    val other = Bundle().apply {
      putCharSequence("text", "Enviou um vídeo")
      putLong("time", 1_000L)
      putCharSequence("sender", "Ana")
      putParcelable("uri", Uri.parse("content://com.whatsapp.w4b.provider.media/item/1"))
      putString("type", "video/mp4")
    }
    val extras = Bundle().apply {
      putParcelableArray(Notification.EXTRA_MESSAGES, arrayOf<android.os.Parcelable>(visible))
      putParcelableArray(Notification.EXTRA_HISTORIC_MESSAGES, arrayOf<android.os.Parcelable>(other, same))
    }
    val notice = NotificationContent.parse(
      postTime = 5_000L,
      title = "Ana",
      text = "Enviou um vídeo",
      bigText = "",
      lines = emptyList(),
      conversationTitle = "Ana",
      messaging = NotificationContent.messagingLines(extras),
    ).single()

    assertEquals("", notice.dataUri)
    val matched = NotificationContent.videoUriFromHistory(extras, notice)
    assertEquals("content://com.whatsapp.w4b.provider.media/item/8", matched?.first)
    val unrelated = notice.copy(message = "bom dia", receivedAt = 9_000L)
    assertEquals(null, NotificationContent.videoUriFromHistory(extras, unrelated))
  }
}
