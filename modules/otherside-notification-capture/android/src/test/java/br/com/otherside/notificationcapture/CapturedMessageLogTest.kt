package br.com.otherside.notificationcapture

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapturedMessageLogTest {
  @Test
  fun `mensagem apagada nao substitui o texto ja guardado`() {
    val stored = CapturedMessageLog.incorporate(JSONArray(), listOf(notice("preco", "O valor combinado fica 150.", 1_000)))
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("aviso", "Mensagem apagada", 1_000)),
    )

    assertEquals(1, next.records.length())
    val row = next.records.getJSONObject(0)
    assertEquals("O valor combinado fica 150.", row.getString("message"))
    assertTrue(row.getBoolean("deleted"))
    assertTrue(row.getBoolean("textPreserved"))
    assertEquals("preco", row.getString("id"))
  }

  @Test
  fun `this message was deleted tambem nao substitui o texto`() {
    val stored = CapturedMessageLog.incorporate(JSONArray(), listOf(notice("id", "texto original", 5_000)))
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("aviso", "This message was deleted", 5_000)),
    )

    assertEquals("texto original", next.records.getJSONObject(0).getString("message"))
    assertTrue(next.records.getJSONObject(0).getBoolean("deleted"))
  }

  @Test
  fun `voce apagou esta mensagem marca sem trocar o texto`() {
    val stored = CapturedMessageLog.incorporate(JSONArray(), listOf(notice("id", "texto original", 5_000)))
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("aviso", "Você apagou esta mensagem", 5_000)),
    )

    assertEquals("texto original", next.records.getJSONObject(0).getString("message"))
    assertTrue(next.records.getJSONObject(0).getBoolean("deleted"))
  }

  @Test
  fun `a mensagem ao lado no mesmo chat nao e marcada`() {
    val stored = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(
        notice("vizinha", "Combinado, eu envio.", 1_000),
        notice("some", "Detalhe que saiu.", 2_000),
        notice("outra", "Mando sem a caixa.", 3_000),
      ),
    )
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(
        notice("a1", "Mensagem apagada", 2_000),
        notice("a2", "This message was deleted", 3_000),
      ),
    )

    assertEquals(3, next.records.length())
    val neighbor = row(next.records, "vizinha")
    assertEquals("Combinado, eu envio.", neighbor.getString("message"))
    assertFalse(neighbor.getBoolean("deleted"))
    val first = row(next.records, "some")
    assertEquals("Detalhe que saiu.", first.getString("message"))
    assertTrue(first.getBoolean("deleted"))
    val second = row(next.records, "outra")
    assertEquals("Mando sem a caixa.", second.getString("message"))
    assertTrue(second.getBoolean("deleted"))
  }

  @Test
  fun `sem texto original ficam so os avisos que o WhatsApp entregou`() {
    val next = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(
        notice("a", "Mensagem apagada", 1_000),
        notice("b", "Mensagem apagada", 2_000),
        notice("c", "This message was deleted", 3_000),
      ),
    )

    assertEquals(3, next.records.length())
    assertEquals(
      listOf("This message was deleted", "Mensagem apagada", "Mensagem apagada"),
      messages(next.records),
    )
    for (index in 0 until next.records.length()) {
      val row = next.records.getJSONObject(index)
      assertTrue(row.getBoolean("deleted"))
      assertFalse(row.getBoolean("textPreserved"))
    }
  }

  @Test
  fun `repetir o aviso nao duplica nem apaga o texto`() {
    val stored = CapturedMessageLog.incorporate(JSONArray(), listOf(notice("id", "texto original", 1_000)))
    val once = CapturedMessageLog.incorporate(stored.records, listOf(notice("aviso", "Mensagem apagada", 1_000)))
    val twice = CapturedMessageLog.incorporate(once.records, listOf(notice("aviso", "Mensagem apagada", 1_000)))

    assertEquals(once.records.toString(), twice.records.toString())
    assertEquals("texto original", twice.records.getJSONObject(0).getString("message"))
    assertTrue(twice.changed.isEmpty())
  }

  @Test
  fun `previa unica de apagada nao mexe no que ja estava guardado`() {
    val stored = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(notice("id", "texto original", 4_000, matchDeletionByTime = false)),
    )
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("aviso", "Mensagem apagada", 9_000, matchDeletionByTime = false)),
    )

    assertEquals("texto original", row(next.records, "id").getString("message"))
    assertFalse(row(next.records, "id").getBoolean("deleted"))
    assertEquals("Mensagem apagada", row(next.records, "aviso").getString("message"))
    assertFalse(row(next.records, "aviso").getBoolean("textPreserved"))
  }

  @Test
  fun `frase comum que cita o aviso entra como texto normal`() {
    val next = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(notice("id", "Ele falou em mensagem apagada ontem", 1_000)),
    )

    val row = next.records.getJSONObject(0)
    assertEquals("Ele falou em mensagem apagada ontem", row.getString("message"))
    assertFalse(row.getBoolean("deleted"))
    assertTrue(row.getBoolean("textPreserved"))
  }

  @Test
  fun `atualizacao sem anexo nao apaga o status de audio ja salvo`() {
    val stored = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(notice("voz", "Mensagem de voz (0:52)", 1_000, audioStatus = "saved")),
    )
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("voz", "Mensagem de voz (0:52)", 1_000, audioStatus = "not_provided")),
    )

    assertEquals(1, next.records.length())
    assertEquals("Mensagem de voz (0:52)", next.records.getJSONObject(0).getString("message"))
    assertEquals("saved", next.records.getJSONObject(0).getString("audioStatus"))
  }

  @Test
  fun `audio salvo nao volta para acessivel quando o aviso e reentregue`() {
    val stored = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(notice("voz", "🎤 Mensagem de voz (0:28)", 2_000, audioStatus = "accessible")),
    )
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("voz", "🎤 Mensagem de voz (0:28)", 2_000, audioStatus = "saved")),
    )

    assertEquals("saved", next.records.getJSONObject(0).getString("audioStatus"))
    assertEquals("🎤 Mensagem de voz (0:28)", next.records.getJSONObject(0).getString("message"))
  }

  @Test
  fun `atualizacao sem video nao apaga a copia nem o tipo ja salvos`() {
    val stored = CapturedMessageLog.incorporate(
      JSONArray(),
      listOf(
        notice(
          "album",
          "📷 Enviou 4 vídeos",
          1_000,
          audioStatus = "saved",
          attachmentKind = "video",
        ),
      ),
    )
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("album", "📷 Enviou 4 vídeos", 1_000, audioStatus = "not_provided")),
    )

    assertEquals(1, next.records.length())
    val row = next.records.getJSONObject(0)
    assertEquals("📷 Enviou 4 vídeos", row.getString("message"))
    assertEquals("saved", row.getString("audioStatus"))
    assertEquals("video", row.getString("attachmentKind"))
  }

  @Test
  fun `contador no titulo do grupo nao duplica a mesma foto`() {
    val key = "0|com.whatsapp|99|grupo"
    val at = 1_735_300_046_000L
    fun incoming(unread: Int): IncomingCapture {
      val parsed = NotificationContent.parse(
        postTime = at,
        title = "REPUBLICA EEL ($unread mensagens)",
        text = "📷 Enviou uma foto",
        bigText = "",
        lines = emptyList(),
        conversationTitle = "REPUBLICA EEL ($unread mensagens)",
        messaging = listOf(
          MessagingLine("📷 Enviou uma foto", at, "~ Eng Reginaldo F Costa"),
        ),
      ).single()
      val id = NotificationContent.idFor("com.whatsapp", key, parsed)
      return IncomingCapture(
        notification = CapturedNotification(
          id = id,
          conversation = parsed.conversation,
          sender = parsed.sender,
          message = parsed.message,
          receivedAt = parsed.receivedAt,
          packageName = "com.whatsapp",
          isDemo = false,
          audioStatus = AudioAttachmentDiagnostics.NOT_APPLICABLE,
          attachmentKind = PreservedAudio.KIND_IMAGE,
        ),
        matchDeletionByTime = parsed.matchDeletionByTime,
      )
    }

    val first = CapturedMessageLog.incorporate(JSONArray(), listOf(incoming(34)))
    val second = CapturedMessageLog.incorporate(first.records, listOf(incoming(35)))

    assertEquals(1, second.records.length())
    assertEquals("REPUBLICA EEL", second.records.getJSONObject(0).getString("conversation"))
  }

  @Test
  fun `se o texto chegar depois do aviso, o aviso nao fica no lugar`() {
    val stored = CapturedMessageLog.incorporate(JSONArray(), listOf(notice("aviso", "Mensagem apagada", 1_000)))
    val next = CapturedMessageLog.incorporate(
      stored.records,
      listOf(notice("real", "texto original", 1_000)),
    )

    assertEquals(1, next.records.length())
    assertEquals("texto original", next.records.getJSONObject(0).getString("message"))
    assertTrue(next.records.getJSONObject(0).getBoolean("deleted"))
    assertTrue(next.records.getJSONObject(0).getBoolean("textPreserved"))
  }

  private fun notice(
    id: String,
    text: String,
    time: Long,
    matchDeletionByTime: Boolean = true,
    audioStatus: String = "not_applicable",
    attachmentKind: String = "",
  ): IncomingCapture = IncomingCapture(
    notification = CapturedNotification(
      id = id,
      conversation = "Cliente",
      sender = "Ana",
      message = text,
      receivedAt = time,
      packageName = "com.whatsapp.w4b",
      isDemo = false,
      audioStatus = audioStatus,
      attachmentKind = attachmentKind,
    ),
    matchDeletionByTime = matchDeletionByTime,
  )

  private fun row(array: JSONArray, id: String): JSONObject {
    for (index in 0 until array.length()) {
      val item = array.getJSONObject(index)
      if (item.getString("id") == id) return item
    }
    throw AssertionError("não achei $id")
  }

  private fun messages(array: JSONArray): List<String> = buildList {
    for (index in 0 until array.length()) add(array.getJSONObject(index).getString("message"))
  }
}
