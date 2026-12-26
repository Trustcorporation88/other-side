package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Test

/** Fotos baixadas muito depois, ligadas pelo número do WhatsApp. Nomes e horários inventados. */
class NoticeNumberLinkerTest {
  private val base = 1_798_000_000_000L
  private val second = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001"
  private val main = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp"
  private val photoText = "📷 Enviou uma foto"

  private fun at(minutes: Double) = base + (minutes * 60_000).toLong()

  private fun card(id: String, minutes: Double, message: String = photoText, who: String = id, seen: Boolean = true) =
    CapturedNotification(
      id = id, conversation = who, sender = who, message = message, receivedAt = at(minutes),
      packageName = "com.whatsapp", isDemo = false,
      attachmentKind = if (message == photoText) PreservedAudio.KIND_IMAGE else "",
      seenAt = if (seen) at(minutes) else 0L,
    )

  private fun file(
    number: Int,
    minutes: Double,
    prefix: String = "IMG",
    root: String = second,
    sent: Boolean = false,
    messageId: String = "",
  ): PreservedAudio {
    val name = "$prefix-20261224-WA%04d.%s".format(number, if (prefix == "IMG") "jpg" else "opus")
    val folder = if (prefix == "IMG") "WhatsApp Images" else "WhatsApp Voice Notes"
    return PreservedAudio(
      id = "f$number${if (root == main) "m" else ""}",
      sourceKey = "$root/Media/$folder/${if (sent) "Sent/" else ""}$name|${100 + number}",
      fileName = name, localPath = "/tmp/$name", sizeBytes = 100L + number, sourcePackage = "com.whatsapp",
      origin = if (sent) PreservedAudio.ORIGIN_SENT else PreservedAudio.ORIGIN_RECEIVED,
      originalModifiedAt = at(minutes), preservedAt = at(minutes),
      kind = if (prefix == "IMG") PreservedAudio.KIND_IMAGE else PreservedAudio.KIND_AUDIO,
      messageId = messageId,
      fileModifiedAt = if (prefix == "IMG") at(minutes) else 0L,
    )
  }

  private fun link(cards: List<CapturedNotification>, files: List<PreservedAudio>): Map<String, String> =
    NoticeNumberLinker.link(cards, files, NoticeImageLinker.link(cards, files))

  /** Foto 10 na hora, 11 e 12 baixadas uma hora depois, vídeo 13 não guardado, foto 14 na hora. */
  private val cards = listOf(
    card("inicio", 0.0),
    card("ana", 20.0),
    card("bia", 30.0),
    card("video", 40.0, message = "🎥 Enviou um vídeo (0:11)"),
    card("fim", 90.0),
  )
  private val files = listOf(file(10, 0.02), file(11, 80.0), file(12, 80.0), file(14, 90.02))

  @Test
  fun `fotos atrasadas seguem a ordem das mensagens`() {
    assertEquals(mapOf("f11" to "ana", "f12" to "bia"), link(cards, files))
  }

  @Test
  fun `numero a mais sem aviso cancela tudo`() {
    val withGap = files.dropLast(1) + file(15, 90.02)
    assertEquals(emptyMap<String, String>(), link(cards, withGap))
  }

  @Test
  fun `aviso a mais cancela tudo`() {
    assertEquals(emptyMap<String, String>(), link(cards + card("carlos", 35.0), files))
  }

  @Test
  fun `tipo diferente na mesma posicao cancela tudo`() {
    val swapped = listOf(
      card("inicio", 0.0),
      card("video", 20.0, message = "🎥 Enviou um vídeo (0:11)"),
      card("ana", 30.0),
      card("bia", 40.0),
      card("fim", 90.0),
    )
    assertEquals(emptyMap<String, String>(), link(swapped, files))
  }

  @Test
  fun `sem uma foto certa depois delas ainda nao da para saber`() {
    assertEquals(emptyMap<String, String>(), link(cards.dropLast(1), files.dropLast(1)))
  }

  @Test
  fun `mensagens de pessoas diferentes no mesmo instante cancelam`() {
    val together = cards.map { if (it.id == "bia") card("bia", 20.01) else it }
    assertEquals(emptyMap<String, String>(), link(together, files))
  }

  @Test
  fun `resumo repetido nao conta como mensagem`() {
    val copy = card("resumo", 50.0, who = "Grupo").copy(sender = "Grupo: Zeca")
    assertEquals(mapOf("f11" to "ana", "f12" to "bia"), link(cards + copy, files))
  }

  @Test
  fun `conversa desconhecida com duas contas em uso cancela`() {
    assertEquals(emptyMap<String, String>(), link(cards, files + file(3, 10.0, root = main)))
  }

  @Test
  fun `conversa que ja mostrou de qual conta e conta certo`() {
    val known = cards.map { it.id }.filter { it != "inicio" && it != "fim" }.mapIndexed { index, who ->
      card("antes-$who", -100.0 + index * 10, who = who) to file(1 + index, -100.0 + index * 10 + 0.02)
    }
    val other = card("outra-antes", -50.0, who = "outra") to file(7, -49.98, root = main)
    val otherNow = card("outra-agora", 25.0, who = "outra")
    assertEquals(
      mapOf("f11" to "ana", "f12" to "bia"),
      link(cards + known.map { it.first } + other.first + otherNow, files + known.map { it.second } + other.second),
    )
  }

  @Test
  fun `audio e foto enviada tambem servem de referencia`() {
    val voice = card("voz", 0.0, message = "🎤 Mensagem de voz (0:10)")
    val links = link(
      listOf(voice) + cards.drop(1).dropLast(1),
      listOf(file(10, 0.02, prefix = "PTT"), file(11, 80.0), file(12, 80.0), file(14, 90.0, sent = true)),
    )
    assertEquals(mapOf("f11" to "ana", "f12" to "bia"), links)
  }

  @Test
  fun `arquivo gravado antes da mensagem cancela`() {
    assertEquals(
      emptyMap<String, String>(),
      link(cards, listOf(file(10, 0.02), file(11, 10.0), file(12, 80.0), file(14, 90.02))),
    )
  }

  @Test
  fun `aviso antigo sem a hora em que apareceu cancela`() {
    assertEquals(
      emptyMap<String, String>(),
      link(cards.map { if (it.id == "ana") card("ana", 20.0, seen = false) else it }, files),
    )
  }

  @Test
  fun `ligacao pelo numero continua quando a referencia sai da lista`() {
    val saved = files.map { if (it.id == "f11") it.copy(messageId = "ana", orderLink = true) else it }
    assertEquals("ana", NoticeImageLinker.link(cards.drop(1), saved)["f11"])
  }

  @Test
  fun `reacao a uma foto nao e uma foto`() {
    assertEquals(
      false,
      WhatsAppAudioPreserver.isPhotoNotice(card("r", 0.0, message = "Reagiu com ❤️ a: \"📷 Foto\"")),
    )
  }
}
