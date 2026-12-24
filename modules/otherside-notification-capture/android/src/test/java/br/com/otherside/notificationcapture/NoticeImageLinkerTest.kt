package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Test

/** Regras de "qual foto é de qual mensagem", sem Android. Nomes e horários inventados. */
class NoticeImageLinkerTest {
  private val base = 1_798_000_000_000L
  private val folder = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private"

  private fun card(
    id: String,
    seconds: Double,
    who: String = id,
    message: String = "📷 Enviou uma foto",
    pkg: String = "com.whatsapp",
    seen: Double? = null,
  ) = CapturedNotification(
    id = id,
    conversation = who,
    sender = who,
    message = message,
    receivedAt = base + (seconds * 1000).toLong(),
    packageName = pkg,
    isDemo = false,
    attachmentKind = PreservedAudio.KIND_IMAGE,
    seenAt = seen?.let { base + (it * 1000).toLong() } ?: 0L,
  )

  private fun photo(
    number: Int,
    seconds: Double,
    messageId: String = "",
    origin: String = PreservedAudio.ORIGIN_RECEIVED,
    exact: Boolean = false,
    dir: String = folder,
    pkg: String = "com.whatsapp",
  ): PreservedAudio {
    val name = "IMG-20261224-WA%04d.jpg".format(number)
    val at = base + (seconds * 1000).toLong()
    return PreservedAudio(
      id = "p$number",
      sourceKey = "$dir/$name|${1000 + number}",
      fileName = name,
      localPath = "/tmp/$name",
      sizeBytes = 1000L + number,
      sourcePackage = pkg,
      origin = origin,
      originalModifiedAt = at,
      preservedAt = at,
      kind = PreservedAudio.KIND_IMAGE,
      messageId = messageId,
      fileModifiedAt = at,
      exactLink = exact,
    )
  }

  private fun link(cards: List<CapturedNotification>, photos: List<PreservedAudio>): Map<String, String> =
    NoticeImageLinker.link(cards, photos).filterValues { it.isNotEmpty() }

  @Test
  fun `foto que chega com a mensagem fica nela e nao no cartao antigo sem foto`() {
    val links = link(listOf(card("antigo", 0.0), card("novo", 330.0)), listOf(photo(3, 331.0)))
    assertEquals(mapOf("p3" to "novo"), links)
  }

  @Test
  fun `vinculo errado ja gravado e trocado pelo certo`() {
    val links = link(
      listOf(card("antigo", 0.0), card("novo", 330.0)),
      listOf(photo(3, 331.0, messageId = "antigo")),
    )
    assertEquals(mapOf("p3" to "novo"), links)
  }

  @Test
  fun `foto baixada muito depois nao e chutada em nenhuma conversa`() {
    assertEquals(emptyMap<String, String>(), link(listOf(card("ana", 0.0)), listOf(photo(1, 3_300.0))))
  }

  @Test
  fun `duas fotos de pessoas diferentes ficam cada uma na sua`() {
    val links = link(
      listOf(card("ana", 0.0), card("bia", 10.0)),
      listOf(photo(1, 1.0), photo(2, 11.0)),
    )
    assertEquals(mapOf("p1" to "ana", "p2" to "bia"), links)
  }

  @Test
  fun `download que inverteu a ordem segue o numero do WhatsApp`() {
    val links = link(
      listOf(card("ana", 0.0), card("bia", 10.0)),
      listOf(photo(1, 14.0), photo(2, 11.0)),
    )
    assertEquals(mapOf("p1" to "ana", "p2" to "bia"), links)
  }

  @Test
  fun `primeira foto nao baixou e a segunda nao vai para a pessoa errada`() {
    assertEquals(
      mapOf("p2" to "bia"),
      link(listOf(card("ana", 0.0), card("bia", 10.0)), listOf(photo(2, 11.0))),
    )
  }

  @Test
  fun `na duvida entre duas pessoas a foto fica sem dono`() {
    assertEquals(
      emptyMap<String, String>(),
      link(listOf(card("ana", 0.0), card("bia", 1.0)), listOf(photo(1, 2.0))),
    )
  }

  @Test
  fun `tres arquivos juntos na volta da internet nao sao chutados num cartao so`() {
    assertEquals(
      emptyMap<String, String>(),
      link(listOf(card("grupo", 4.0)), listOf(photo(1, 0.0), photo(2, 0.1), photo(3, 0.2))),
    )
  }

  @Test
  fun `aviso de tres fotos fica com as tres`() {
    val links = link(
      listOf(card("ana", 0.0, message = "📷 Enviou 3 fotos")),
      listOf(photo(1, 0.5), photo(2, 1.0), photo(3, 1.5)),
    )
    assertEquals(mapOf("p1" to "ana", "p2" to "ana", "p3" to "ana"), links)
  }

  @Test
  fun `foto lenta sem nenhuma outra por perto ainda liga`() {
    assertEquals(mapOf("p1" to "ana"), link(listOf(card("ana", 0.0)), listOf(photo(1, 70.0))))
  }

  @Test
  fun `foto lenta com outra pessoa por perto fica sem dono`() {
    assertEquals(
      emptyMap<String, String>(),
      link(listOf(card("ana", 0.0), card("bia", 40.0)), listOf(photo(1, 70.0))),
    )
  }

  @Test
  fun `mensagem recebida offline usa a hora em que o aviso apareceu`() {
    assertEquals(
      mapOf("p1" to "ana"),
      link(listOf(card("ana", 0.0, seen = 2_700.0)), listOf(photo(1, 2_699.0))),
    )
  }

  @Test
  fun `foto que eu enviei nao entra no cartao de quem me mandou`() {
    assertEquals(
      emptyMap<String, String>(),
      link(listOf(card("ana", 0.0)), listOf(photo(1, 2.0, origin = PreservedAudio.ORIGIN_SENT))),
    )
  }

  @Test
  fun `foto que veio dentro do aviso e intocavel e tira o cartao da disputa`() {
    val links = link(
      listOf(card("ana", 0.0), card("bia", 5_000.0)),
      listOf(photo(1, 9_000.0, messageId = "ana", exact = true), photo(2, 1.0)),
    )
    assertEquals(mapOf("p1" to "ana"), links)
  }

  @Test
  fun `vinculo com mensagem que ja saiu da lista nao e mexido`() {
    assertEquals(
      mapOf("p1" to "antiga"),
      link(listOf(card("ana", 0.0)), listOf(photo(1, 1.0, messageId = "antiga"))),
    )
  }

  @Test
  fun `conta pessoal e Business nao trocam foto`() {
    assertEquals(
      emptyMap<String, String>(),
      link(listOf(card("loja", 0.0, pkg = "com.whatsapp.w4b")), listOf(photo(1, 1.0))),
    )
  }
}
