package br.com.otherside.notificationcapture

import kotlin.math.abs

/**
 * Foto baixada muito depois da mensagem (celular sem internet, download só no Wi-Fi).
 *
 * O WhatsApp numera cada arquivo quando a mensagem chega (IMG-20261224-WA0100) e mantém o número
 * mesmo que o download termine horas depois. Entre dois arquivos com mensagem certa, se a
 * quantidade de números é igual à de avisos de mídia, cada número só pode ser de um aviso.
 *
 * Só entram na conta avisos que com certeza usam um número. O que não é contado (figurinha,
 * documento, foto recebida com a conversa aberta) deixa números sobrando, e aí nada é ligado.
 */
internal object NoticeNumberLinker {
  /** O relógio do aviso e o do arquivo não batem no segundo. */
  private const val SLACK_MS = 15_000L
  /** Mensagens mais próximas que isto podem ter sido numeradas em outra ordem. */
  private const val MIN_GAP_MS = 3_000L
  /** O arquivo enviado pode demorar para ser gravado depois de ganhar o número. */
  private const val SEND_DELAY_MS = 30_000L

  private val FILE_NAME = Regex("""^[A-Z]{3}-(\d{8})-WA(\d{4,})\b""")
  private val MEDIA_LINE = Regex(
    "^(\uD83D\uDCF7|\uD83D\uDCF8|\uD83C\uDFA5|\uD83D\uDCF9|\uD83C\uDFA4)\\s*(?:(?:enviou|sent)\\s+)?(?:(um|uma|an?|\\d{1,2})\\s+)?" +
      "(?:fotos?|imagens?|photos?|images?|v[ií]deos?|mensagem de voz|voice message)(?:\\s*\\(\\d{1,2}:\\d{2}(?::\\d{2})?\\))?$",
    RegexOption.IGNORE_CASE,
  )

  private class NumberedFile(val media: PreservedAudio, val account: String, val day: String, val number: Long) {
    val sent = media.origin == PreservedAudio.ORIGIN_SENT
    val savedAt = if (media.fileModifiedAt > 0L) media.fileModifiedAt else media.originalModifiedAt
  }

  private class Event(val notice: CapturedNotification, val kind: String, val count: Int) {
    val conversation = conversationOf(notice)
    val author = SummaryCopy.author(notice)
  }

  private class Anchor(val number: Long, val at: Long, val noticeId: String = "")

  /** [links] é o resultado de [NoticeImageLinker]. Devolve só as ligações novas: id da foto → id da mensagem. */
  fun link(
    notices: List<CapturedNotification>,
    media: List<PreservedAudio>,
    links: Map<String, String>,
  ): Map<String, String> {
    val files = media.mapNotNull(::numbered)
    if (files.none { it.media.kind == PreservedAudio.KIND_IMAGE && links[it.media.id].isNullOrEmpty() }) return emptyMap()
    val byId = notices.associateBy { it.id }
    val events = notices.mapNotNull(::event)
    val accounts = conversationAccounts(files, links, byId)
    val taken = links.values.toHashSet()
    val out = HashMap<String, String>()
    for (series in files.groupBy { Triple(it.media.sourcePackage, it.account, it.day) }.values) {
      val own = series.groupBy { it.number }.mapValues { (_, copies) -> copies.minBy { it.savedAt } }
      val (pkg, account, day) = series.first().let { Triple(it.media.sourcePackage, it.account, it.day) }
      val otherAccountInUse = files.any { it.media.sourcePackage == pkg && it.day == day && it.account != account }
      val anchors = anchors(own, events, links, byId, pkg, account, accounts)
      // O aviso que já tem o próprio número não disputa os números do meio.
      val anchored = own.values.mapNotNullTo(HashSet()) { links[it.media.id]?.takeIf(String::isNotEmpty) }
      anchors.mapTo(anchored) { it.noticeId }
      for ((from, to) in anchors.zipWithNext()) {
        val slots = (from.number + 1 until to.number).toList()
        if (slots.isEmpty() || slots.size > 200 || from.at >= to.at) continue
        if (slots.none { own[it].isOpenPhoto(links) }) continue
        val between = events.filter { it.notice.packageName == pkg && it.notice.id !in anchored }
          .filter { event -> accounts[event.conversation].let { it == null || it == account } }
          .filter { momentOf(it.notice) in from.at..to.at }
        // Sem saber de qual conta é a conversa, o número dela pode estar na outra pasta.
        if (otherAccountInUse && between.any { accounts[it.conversation] == null }) continue
        assign(slots, between, own, links, taken)?.let(out::putAll)
      }
    }
    return out
  }

  private fun assign(
    slots: List<Long>,
    events: List<Event>,
    files: Map<Long, NumberedFile>,
    links: Map<String, String>,
    taken: Set<String>,
  ): Map<String, String>? {
    if (events.sumOf { it.count } != slots.size) return null
    if (events.any { it.notice.seenAt <= 0L || it.notice.id in taken }) return null
    val ordered = events.sortedWith(compareBy({ it.notice.seenAt }, { it.notice.receivedAt }))
    for ((one, next) in ordered.zipWithNext()) {
      if (next.notice.receivedAt < one.notice.receivedAt) return null
      if (one.author != next.author && next.notice.seenAt - one.notice.seenAt < MIN_GAP_MS) return null
    }
    val expected = ordered.flatMap { event -> List(event.count) { event } }
    val found = HashMap<String, String>()
    for ((number, event) in slots.zip(expected)) {
      val file = files[number] ?: continue
      if (file.sent || file.media.kind != event.kind || file.savedAt < event.notice.seenAt - SLACK_MS) return null
      if (file.isOpenPhoto(links)) found[file.media.id] = event.notice.id
    }
    return found
  }

  /** Arquivos cujo horário de chegada é conhecido, em ordem de número. */
  private fun anchors(
    files: Map<Long, NumberedFile>,
    events: List<Event>,
    links: Map<String, String>,
    byId: Map<String, CapturedNotification>,
    pkg: String,
    account: String,
    accounts: Map<String, String?>,
  ): List<Anchor> {
    val out = ArrayList<Anchor>()
    var earliestAfter = Long.MAX_VALUE
    for (file in files.values.sortedByDescending { it.number }) {
      val late = file.savedAt > earliestAfter
      earliestAfter = minOf(earliestAfter, file.savedAt)
      val anchor = when {
        file.media.kind == PreservedAudio.KIND_IMAGE && !links[file.media.id].isNullOrEmpty() ->
          byId[links[file.media.id]]?.takeIf { it.packageName == pkg }
            ?.let { Anchor(file.number, momentOf(it), it.id) }
        late -> null
        file.sent -> file.savedAt.takeIf { saved ->
          events.none { it.notice.packageName == pkg && momentOf(it.notice) in saved - SEND_DELAY_MS..saved + MIN_GAP_MS }
        }?.let { Anchor(file.number, it) }
        file.media.kind == PreservedAudio.KIND_AUDIO -> voiceNotice(file, files, events, pkg, account, accounts)
            ?.let { Anchor(file.number, momentOf(it), it.id) }
        else -> null
      }
      if (anchor != null) out.add(anchor)
    }
    return out.asReversed()
  }

  /** Áudio de voz baixa sozinho na hora. Vale quando há um aviso só e um arquivo só por perto. */
  private fun voiceNotice(
    file: NumberedFile,
    files: Map<Long, NumberedFile>,
    events: List<Event>,
    pkg: String,
    account: String,
    accounts: Map<String, String?>,
  ): CapturedNotification? {
    val notice = events.filter {
      it.kind == PreservedAudio.KIND_AUDIO && it.notice.packageName == pkg &&
        abs(momentOf(it.notice) - file.savedAt) <= SLACK_MS
    }.singleOrNull()?.takeIf { event -> accounts[event.conversation].let { it == null || it == account } } ?: return null
    val alone = files.values.none {
      it !== file && it.media.kind == PreservedAudio.KIND_AUDIO && abs(it.savedAt - momentOf(notice.notice)) <= SLACK_MS
    }
    return notice.notice.takeIf { alone }
  }

  /** Conversa → pasta da conta, aprendida com o que já foi ligado. Conversa vista nas duas fica de fora. */
  private fun conversationAccounts(
    files: List<NumberedFile>,
    links: Map<String, String>,
    byId: Map<String, CapturedNotification>,
  ): Map<String, String?> {
    val seen = HashMap<String, HashSet<String>>()
    for (file in files) {
      val notice = byId[links[file.media.id] ?: file.media.messageId] ?: continue
      if (notice.packageName == file.media.sourcePackage) {
        seen.getOrPut(conversationOf(notice)) { HashSet() }.add(file.account)
      }
    }
    return seen.mapValues { it.value.singleOrNull() }
  }

  private fun NumberedFile?.isOpenPhoto(links: Map<String, String>): Boolean =
    this != null && !sent && media.kind == PreservedAudio.KIND_IMAGE && links[media.id] == ""

  private fun numbered(media: PreservedAudio): NumberedFile? {
    val name = FILE_NAME.find(media.fileName) ?: return null
    val path = PartialCopyDedup.sourcePathOf(media.sourceKey.substringBefore("|link|")) ?: return null
    val account = path.substringBefore("/Media/", "")
    if (account.isEmpty()) return null
    return NumberedFile(media, account, name.groupValues[1], name.groupValues[2].toLong())
  }

  private fun event(notice: CapturedNotification): Event? {
    if (notice.outgoing || SummaryCopy.isCopy(notice) || WhatsAppSystemNotice.isHiddenProgress(notice)) return null
    val match = MEDIA_LINE.find(NoticeDocumentMatch.stripInvisible(notice.message).trim()) ?: return null
    val kind = when (match.groupValues[1]) {
      "\uD83D\uDCF7", "\uD83D\uDCF8" -> PreservedAudio.KIND_IMAGE
      "\uD83C\uDFA4" -> PreservedAudio.KIND_AUDIO
      else -> PreservedAudio.KIND_VIDEO
    }
    return Event(notice, kind, match.groupValues[2].toIntOrNull()?.coerceAtLeast(1) ?: 1)
  }

  private fun conversationOf(notice: CapturedNotification): String =
    notice.packageName + "\u0000" + NotificationContent.stableConversationTitle(notice.conversation).trim().lowercase()

  private fun momentOf(notice: CapturedNotification): Long =
    if (notice.seenAt > 0L) notice.seenAt else notice.receivedAt
}
