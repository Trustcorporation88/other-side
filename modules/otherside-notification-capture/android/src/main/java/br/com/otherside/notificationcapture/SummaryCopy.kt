package br.com.otherside.notificationcapture

import java.util.Locale

/**
 * O WhatsApp publica a mensagem com o horário dela e, junto, um resumo da mesma conversa.
 * O resumo chega com outro remetente ("Grupo: Pessoa") e com o horário da publicação, e pode ser
 * republicado muito depois. Sem isto a mesma foto virava dois cartões, e o que sobrava sem arquivo
 * disputava a próxima foto de outra conversa.
 */
internal object SummaryCopy {
  /** O resumo pode sair um instante antes da mensagem. */
  private const val BEFORE_MS = 15_000L
  private const val REPOST_MS = 24L * 60 * 60 * 1000
  private val GROUP_COUNTER = Regex("""\s*\(\d+\s+(?:mensagens?|messages?)\)""", RegexOption.IGNORE_CASE)

  private fun normalize(value: String): String =
    value.replace(Regex("\\s+"), " ").trim().lowercase(Locale.ROOT)

  /** Remetente sem o "Grupo: " que só o resumo põe na frente. */
  fun person(notice: CapturedNotification): String {
    val sender = normalize(notice.sender.replace(GROUP_COUNTER, ""))
    val group = normalize(NotificationContent.stableConversationTitle(notice.conversation))
    return if (group.isNotEmpty() && sender.startsWith("$group: ")) sender.removePrefix("$group: ") else sender
  }

  /** Conta + conversa + pessoa: "de quem é" para decidir se duas fotos podem se confundir. */
  fun author(notice: CapturedNotification): String = listOf(
    notice.packageName,
    normalize(NotificationContent.stableConversationTitle(notice.conversation)),
    person(notice),
  ).joinToString("\u0000")

  fun isCopy(notice: CapturedNotification): Boolean =
    notice.summaryCopy || person(notice) != normalize(notice.sender.replace(GROUP_COUNTER, ""))

  /**
   * Devolve a lista sem os resumos que têm a mensagem original. [onMerged] recebe o id do resumo
   * e o id que ficou, para a mídia já ligada acompanhar. Resumo sem original continua na lista.
   */
  fun collapse(
    notices: List<CapturedNotification>,
    onMerged: (from: String, to: String) -> Unit,
  ): List<CapturedNotification> {
    if (notices.none(::isCopy)) return notices
    val originals = HashMap<String, MutableList<Int>>()
    val out = ArrayList<CapturedNotification?>(notices)
    notices.forEachIndexed { index, notice ->
      if (!isCopy(notice)) originals.getOrPut(contentKey(notice)) { ArrayList() }.add(index)
    }
    notices.forEachIndexed { index, copy ->
      if (!isCopy(copy) || DeletedMessage.isPlaceholder(copy.message)) return@forEachIndexed
      val target = originals[contentKey(copy)].orEmpty()
        .filter { copy.receivedAt - notices[it].receivedAt in -BEFORE_MS..REPOST_MS }
        .minByOrNull { kotlin.math.abs(copy.receivedAt - notices[it].receivedAt) }
        ?: return@forEachIndexed
      val original = out[target] ?: return@forEachIndexed
      out[target] = CapturedMessageLog.preserveStoredMessage(original, copy)
      out[index] = null
      if (copy.id != original.id) onMerged(copy.id, original.id)
    }
    return out.filterNotNull()
  }

  private fun contentKey(notice: CapturedNotification): String =
    author(notice) + "\u0000" + normalize(NoticeDocumentMatch.messageForDedup(notice.message))
}
