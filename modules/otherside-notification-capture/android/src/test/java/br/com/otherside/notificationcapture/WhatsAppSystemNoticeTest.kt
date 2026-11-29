package br.com.otherside.notificationcapture

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppSystemNoticeTest {
  private val at = 1_700_000_000_000L

  @Test
  fun `envio vira cartao na conversa e sending sem chat so fica oculto`() {
    val sending = CapturedNotification(
      id = "p1",
      conversation = "WhatsApp",
      sender = "WhatsApp",
      message = "Enviando 2 vídeos para Amor",
      receivedAt = at,
      packageName = "com.whatsapp",
      isDemo = false,
    )
    val pieces = WhatsAppSystemNotice.capturesFor("com.whatsapp", "WhatsApp", sending, false, false)
    assertEquals(2, pieces.size)
    assertTrue(pieces[0].notification.systemProgress)
    assertEquals("Enviando 2 vídeos para Amor", pieces[0].notification.message)
    assertNull(pieces[0].lookup)
    val card = pieces[1].notification
    assertEquals("Amor", card.conversation)
    assertEquals("Enviou 2 vídeos", card.message)
    assertTrue(card.outgoing)
    assertTrue(!card.systemProgress)
    assertEquals(true, pieces[1].lookup?.outgoing)
    assertEquals(2, pieces[1].lookup?.slots)
    assertEquals(at, card.receivedAt)
    assertEquals(card.id, pieces[1].lookup?.id)

    val dots = sending.copy(id = "p2", message = "Sending...")
    val only = WhatsAppSystemNotice.capturesFor("com.whatsapp", "WhatsApp", dots, false, false)
    assertEquals(1, only.size)
    assertTrue(only[0].notification.systemProgress)
    assertNull(only[0].lookup)

    val person = sending.copy(conversation = "Amor", sender = "João", message = "Enviando 2 vídeos para Amor")
    val kept = WhatsAppSystemNotice.capturesFor("com.whatsapp", "Amor", person, true, false)
    assertEquals(1, kept.size)
    assertTrue(!kept[0].notification.systemProgress)
    assertEquals("p1", kept[0].lookup?.id)
    assertEquals(false, kept[0].lookup?.outgoing)
  }

  @Test
  fun `ingles e business tambem e um oi nao some`() {
    val send = WhatsAppSystemNotice.videoSend(
      "WhatsApp Business",
      "WhatsApp Business",
      "WhatsApp Business",
      "Sending video to Amor",
    )
    assertEquals("Amor", send?.chat)
    assertEquals(1, send?.count)
    assertEquals("Vídeo", WhatsAppSystemNotice.videoMessage(1))
    assertTrue(WhatsAppSystemNotice.isProgress("WhatsApp", "WhatsApp", "WhatsApp", "Downloading..."))
    assertTrue(WhatsAppSystemNotice.isProgress("WhatsApp", "WhatsApp", "WhatsApp", "Baixando vídeo"))
    assertTrue(!WhatsAppSystemNotice.isProgress("WhatsApp", "WhatsApp", "WhatsApp", "Oi"))
    assertEquals(2, WhatsAppSystemNotice.videoSlots("Enviou 2 vídeos"))
    assertEquals(1, WhatsAppSystemNotice.videoSlots("Vídeo"))
  }

  @Test
  fun `json antigo sem as marcas continua mensagem`() {
    val restored = CapturedNotification.fromJson(
      JSONObject().apply {
        put("id", "old")
        put("conversation", "Ana")
        put("sender", "Ana")
        put("message", "bom dia")
        put("receivedAt", 1L)
        put("packageName", "com.whatsapp")
      },
    )
    assertEquals(false, restored.systemProgress)
    assertEquals(false, restored.outgoing)
  }

  @Test
  fun `mais videos no mesmo envio reabrem a busca sem apagar o que ja entrou`() {
    val first = WhatsAppSystemNotice.outgoingCard(
      "com.whatsapp",
      WhatsAppSystemNotice.VideoSend("Amor", 1),
      at,
    ).copy(audioStatus = AudioAttachmentDiagnostics.SAVED)
    val second = WhatsAppSystemNotice.outgoingCard(
      "com.whatsapp",
      WhatsAppSystemNotice.VideoSend("Amor", 2),
      at,
    )
    val merged = CapturedMessageLog.preserveStoredMessage(first, second)
    assertEquals("Enviou 2 vídeos", merged.message)
    assertEquals(AudioAttachmentDiagnostics.NOT_PROVIDED, merged.audioStatus)
    assertTrue(merged.outgoing)
    assertEquals(PreservedAudio.KIND_VIDEO, merged.attachmentKind)
  }
}
