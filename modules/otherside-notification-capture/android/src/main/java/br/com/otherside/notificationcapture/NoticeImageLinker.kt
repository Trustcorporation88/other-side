package br.com.otherside.notificationcapture

import kotlin.math.abs

/**
 * Decide de qual mensagem é cada foto quando o WhatsApp não põe o arquivo no aviso.
 * Só existe o horário para comparar, então a regra é: na dúvida, a foto fica sem dono.
 * É melhor o cartão dizer que não sabe do que mostrar a foto de outra pessoa.
 *
 * Tudo é recalculado do zero a cada mudança. Um vínculo antigo errado se corrige sozinho.
 * A foto baixada muito depois da mensagem é tratada em [NoticeNumberLinker].
 */
internal object NoticeImageLinker {
  /** Com o download automático ligado, a foto chega junto com a mensagem. */
  const val ARRIVAL_MS = 15_000L
  /** Rede lenta. Só vale se não houver outra pessoa com foto por perto. */
  const val WINDOW_MS = 2L * 60 * 1000
  /** Distância em que uma foto isolada é claramente da mensagem ao lado. */
  private const val CLOSE_MS = 5_000L
  /** O segundo candidato precisa estar pelo menos isto mais longe. */
  private const val MARGIN_MS = 3_000L

  private val WHATSAPP_NUMBER = Regex("""-(\d{8})-WA(\d{4,})""")
  private val PHOTO_COUNT = Regex("""\b(\d{1,2})\s+(?:fotos|imagens|photos|images)\b""", RegexOption.IGNORE_CASE)

  private class Card(val notice: CapturedNotification) {
    val author = SummaryCopy.author(notice)
    /** "Enviou 4 fotos" espera quatro arquivos. */
    val expected = PHOTO_COUNT.find(notice.message)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 30) ?: 1
    val times = longArrayOf(notice.receivedAt, notice.seenAt).filter { it > 0L }
    var linked = false
  }

  private class Photo(val media: PreservedAudio, val fileAt: Long) {
    val path = PartialCopyDedup.sourcePathOf(media.sourceKey.substringBefore("|link|")).orEmpty()
    private val name = WHATSAPP_NUMBER.find(media.fileName)
    /** Mesma pasta de conta e mesmo dia: os números do WhatsApp podem ser comparados. */
    val series = name?.let { path.substringBefore("/Media/", "") + "|" + it.groupValues[1] }.orEmpty()
    val number = name?.groupValues?.get(2)?.toLongOrNull() ?: 0L
    var card: Card? = null
  }

  private class Edge(val card: Card, val photo: Photo, val distance: Long)

  /**
   * id da foto → id da mensagem ("" = sem dono). Foto que veio dentro do aviso e foto ligada a
   * mensagem que já saiu da lista voltam como estão.
   */
  fun link(notices: List<CapturedNotification>, media: List<PreservedAudio>): Map<String, String> {
    val known = notices.mapTo(HashSet()) { it.id }
    val images = media.filter { it.kind == PreservedAudio.KIND_IMAGE }
    val result = HashMap<String, String>(images.size * 2)
    val settledCards = HashSet<String>()
    // O arquivo que veio no aviso ganha de uma foto ligada só pelo número.
    val exactCards = images.filter(::isExact).mapTo(HashSet()) { it.messageId }
    val settledFiles = HashSet<String>()
    val open = ArrayList<PreservedAudio>()
    for (item in images) {
      val settled = item.messageId.isNotBlank() && (
        isExact(item) || item.messageId !in known || (item.orderLink && item.messageId !in exactCards)
      )
      if (!settled) {
        result[item.id] = ""
        open.add(item)
        continue
      }
      result[item.id] = item.messageId
      settledCards.add(item.messageId)
      settledFiles.add(fileIdentity(item))
    }

    // O mesmo arquivo pode ter mais de uma cópia no índice. Só uma disputa.
    val photos = open
      .filter { fileIdentity(it) !in settledFiles }
      .groupBy(::fileIdentity)
      .map { (_, copies) -> copies.minWith(compareBy({ it.sourceKey.contains("|link|") }, { it.preservedAt })) }
      .map { Photo(it, fileTime(it)) }
      .filter { it.fileAt > 0L }
    val cards = notices
      .filter { WhatsAppAudioPreserver.isPhotoNotice(it) && it.id !in settledCards }
      .filter { !WhatsAppSystemNotice.isHiddenProgress(it) }
      .map(::Card)

    val edges = edges(cards, photos)
    for (group in groups(edges.filter { it.distance <= ARRIVAL_MS })) linkArrivals(group)
    linkSlowDownloads(edges)

    for (photo in photos) photo.card?.let { result[photo.media.id] = it.notice.id }
    return result
  }

  fun isExact(media: PreservedAudio): Boolean =
    media.exactLink || media.sourceKey.startsWith("notification-image://")

  private fun fileIdentity(media: PreservedAudio): String = "${media.fileName}|${media.sizeBytes}"

  /** O disco só é consultado para vínculo antigo, em que o horário guardado pode ter sido reescrito. */
  private fun fileTime(media: PreservedAudio): Long = when {
    media.fileModifiedAt > 0L -> media.fileModifiedAt
    media.messageId.isNotBlank() -> WhatsAppAudioPreserver.realImageFileTime(media)
    else -> media.originalModifiedAt
  }

  private fun edges(cards: List<Card>, photos: List<Photo>): List<Edge> {
    val found = ArrayList<Edge>()
    for (photo in photos) {
      val near = cards.mapNotNull { card ->
        val distance = card.times.minOf { abs(photo.fileAt - it) }
        if (distance <= WINDOW_MS && allowed(card.notice, photo)) Edge(card, photo, distance) else null
      }
      // Aviso da própria conta do arquivo tem preferência sobre o de outra conta.
      val account = NoticeDocumentMatch.accountOf(photo.media.sourcePackage)
      val own = near.filter { NoticeDocumentMatch.accountOf(it.card.notice.packageName) == account }
      found.addAll(own.ifEmpty { near })
    }
    return found
  }

  private fun allowed(notice: CapturedNotification, photo: Photo): Boolean {
    if (!WhatsAppAudioPreserver.accountsCompatible(notice.packageName, photo.path, photo.media.sourcePackage)) return false
    if (photo.media.origin != PreservedAudio.ORIGIN_SENT) return true
    // Foto enviada só pode ser "recebida" quando foi de uma conta deste aparelho para a outra.
    return NoticeDocumentMatch.accountOf(notice.packageName) !=
      NoticeDocumentMatch.accountOf(photo.media.sourcePackage)
  }

  private fun groups(edges: List<Edge>): List<List<Edge>> {
    val byCard = edges.groupBy { it.card }
    val byPhoto = edges.groupBy { it.photo }
    val seen = HashSet<Card>()
    val out = ArrayList<List<Edge>>()
    for (start in byCard.keys) {
      if (!seen.add(start)) continue
      val group = ArrayList<Edge>()
      val queue = ArrayDeque(listOf(start))
      while (queue.isNotEmpty()) {
        for (edge in byCard.getValue(queue.removeFirst())) {
          group.add(edge)
          for (other in byPhoto.getValue(edge.photo)) if (seen.add(other.card)) queue.add(other.card)
        }
      }
      out.add(group)
    }
    return out
  }

  private fun linkArrivals(group: List<Edge>) {
    if (linkInOrder(group)) return
    for (edge in group.sortedBy { it.distance }) {
      if (edge.distance > CLOSE_MS) return
      if (edge.card.linked || edge.photo.card != null) continue
      val limit = edge.distance + MARGIN_MS
      val otherPerson = group.any {
        it.photo === edge.photo && !it.card.linked && it.card.author != edge.card.author && it.distance < limit
      }
      val otherPhoto = group.any {
        it.card === edge.card && it.photo !== edge.photo && it.photo.card == null && it.distance < limit
      }
      if (!otherPerson && !otherPhoto) assign(edge.card, edge.photo)
    }
  }

  /** Tantas fotos quanto o anunciado: a primeira mensagem fica com a primeira foto, e assim por diante. */
  private fun linkInOrder(group: List<Edge>): Boolean {
    val cards = group.map { it.card }.distinct().sortedBy { it.notice.receivedAt }
    val byTime = group.map { it.photo }.distinct().sortedWith(compareBy({ it.fileAt }, { it.number }))
    if (cards.sumOf { it.expected } != byTime.size) return false
    // O número do WhatsApp segue a chegada da mensagem, mesmo quando os downloads terminam fora de ordem.
    val numbered = byTime.all { it.series.isNotEmpty() } && byTime.map { it.series }.distinct().size == 1
    val ordered = if (numbered) byTime.sortedBy { it.number } else byTime
    val slots = cards.flatMap { card -> List(card.expected) { card } }
    val distances = group.associate { (it.card to it.photo) to it.distance }
    for ((card, photo) in slots.zip(ordered)) {
      val distance = distances[card to photo] ?: return false
      // Sem inversão de número, uma foto bem mais perto de outra pessoa indica que faltou alguma.
      if (ordered == byTime && group.any {
          it.photo === photo && it.card.author != card.author && distance - it.distance > MARGIN_MS
        }
      ) {
        return false
      }
    }
    slots.zip(ordered).forEach { (card, photo) -> assign(card, photo) }
    return true
  }

  private fun linkSlowDownloads(edges: List<Edge>) {
    val byPhoto = edges.groupBy { it.photo }
    val byCard = edges.groupBy { it.card }
    val free = byCard.filterKeys { !it.linked }
    for ((card, near) in free) {
      val photos = near.map { it.photo }.filter { it.card == null }
      if (photos.size != card.expected) continue
      if (photos.any { photo -> byPhoto.getValue(photo).any { it.card !== card } }) continue
      photos.forEach { assign(card, it) }
    }
  }

  private fun assign(card: Card, photo: Photo) {
    photo.card = card
    card.linked = true
  }
}
