package br.com.otherside.notificationcapture

import android.content.Context
import java.util.Locale

/**
 * Avisos do próprio WhatsApp sobre envio e download ("Sending...", "Enviando 2 vídeos para Amor").
 * Não são mensagem de conversa: ficam no histórico, somem da lista e não ocupam as 200 vagas.
 * Quando o texto diz para quem o vídeo foi, nasce um cartão nessa conversa e a busca usa Enviados.
 */
internal object WhatsAppSystemNotice {
  data class VideoSend(val chat: String, val count: Int)

  private val PROGRESS = Regex(
    """^(?:sending|enviando|downloading|baixando|receiving|recebendo|uploading|transferring|transferindo)(?:\s+\S.*)?$""",
    RegexOption.IGNORE_CASE,
  )
  private val VIDEO_TO = Regex(
    """^(?:enviando|sending)\s+(?:(?:\d+\s+(?:de|of)\s+)?(\d+|um|uma|a|an)\s+)?v[ií]deos?(?:\s*\(\d+/\d+\))?\s+(?:para|to)\s+(.+)$""",
    RegexOption.IGNORE_CASE,
  )
  private val SLOTS = Regex("""(\d+)\s+v[ií]deos?""", RegexOption.IGNORE_CASE)
  private val LEADING_NON_WORD = Regex("""^[^\p{L}\p{N}]+""")

  fun isAppName(value: String): Boolean {
    val name = value.trim().lowercase(Locale.ROOT).replace('\u00A0', ' ')
    return name == "whatsapp" || name == "whatsapp business"
  }

  fun isProgress(title: String, sender: String, conversation: String, message: String): Boolean {
    if (!isAppName(title) && !isAppName(sender) && !isAppName(conversation)) return false
    return PROGRESS.matches(cleaned(message))
  }

  fun videoSend(title: String, sender: String, conversation: String, message: String): VideoSend? {
    if (!isAppName(title) && !isAppName(sender) && !isAppName(conversation)) return null
    val match = VIDEO_TO.matchEntire(cleaned(message)) ?: return null
    val chat = match.groupValues[2].trim().trimEnd('.', '…').trim()
    if (chat.isBlank() || isAppName(chat)) return null
    val count = match.groupValues[1].toIntOrNull()?.coerceIn(1, 30) ?: 1
    return VideoSend(chat, count)
  }

  fun videoSlots(message: String): Int =
    SLOTS.find(message)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 30) ?: 1

  fun videoMessage(count: Int): String =
    if (count <= 1) "Vídeo" else "Enviou $count vídeos"

  fun outgoingId(packageName: String, chat: String, receivedAt: Long): String {
    val minute = receivedAt / 60_000L
    val key = "${NoticeVideoMatch.accountOf(packageName)}|${chat.trim().lowercase(Locale.ROOT)}|$minute"
    return "sent-video|" + key.hashCode().toUInt().toString(16)
  }

  fun isHiddenProgress(record: CapturedNotification): Boolean =
    record.systemProgress || isProgress("", record.sender, record.conversation, record.message)

  fun countsInCap(record: org.json.JSONObject): Boolean {
    if (record.optBoolean("systemProgress", false)) return false
    return !isProgress(
      "",
      record.optString("sender"),
      record.optString("conversation"),
      record.optString("message"),
    )
  }

  data class StoredCapture(
    val notification: CapturedNotification,
    val lookup: NoticeVideoMatch.Notice? = null,
  )

  /**
   * O aviso de progresso fica gravado e fora da lista. Se ele nomeia o chat do vídeo,
   * o cartão visível é esse chat, no mesmo horário, e a busca olha a pasta Enviados.
   */
  fun capturesFor(
    packageName: String,
    title: String,
    captured: CapturedNotification,
    declaredVideo: Boolean,
    savedVideo: Boolean,
  ): List<StoredCapture> {
    val send = videoSend(title, captured.sender, captured.conversation, captured.message)
    val progress = send != null || isProgress(title, captured.sender, captured.conversation, captured.message)
    if (!progress) {
      val lookup = if (declaredVideo && !savedVideo) {
        NoticeVideoMatch.Notice(packageName, captured.receivedAt, captured.id)
      } else {
        null
      }
      return listOf(StoredCapture(captured, lookup))
    }
    val hidden = captured.copy(
      systemProgress = true,
      attachmentKind = "",
      audioStatus = AudioAttachmentDiagnostics.NOT_APPLICABLE,
      outgoing = false,
    )
    val pieces = ArrayList<StoredCapture>()
    pieces.add(StoredCapture(hidden, null))
    if (send != null) {
      val card = outgoingCard(packageName, send, captured.receivedAt)
      pieces.add(
        StoredCapture(
          card,
          NoticeVideoMatch.Notice(
            packageName,
            captured.receivedAt,
            card.id,
            outgoing = true,
            slots = send.count,
          ),
        ),
      )
    }
    return pieces
  }

  fun outgoingCard(packageName: String, send: VideoSend, receivedAt: Long): CapturedNotification =
    CapturedNotification(
      id = outgoingId(packageName, send.chat, receivedAt),
      conversation = send.chat,
      sender = send.chat,
      message = videoMessage(send.count),
      receivedAt = receivedAt,
      packageName = packageName,
      isDemo = false,
      audioStatus = AudioAttachmentDiagnostics.NOT_PROVIDED,
      attachmentKind = PreservedAudio.KIND_VIDEO,
      outgoing = true,
    )

  /**
   * Avisos de envio já gravados (antes deste cartão existir) ganham o cartão da conversa.
   * O texto de progresso continua no histórico. Não duplica o cartão que já está lá.
   */
  fun materializeOutgoing(context: Context) {
    val records = OtherSideNotificationStore.getAll(context)
    val pending = LinkedHashMap<String, CapturedNotification>()
    for (record in records) {
      val send = videoSend("", record.sender, record.conversation, record.message) ?: continue
      val card = outgoingCard(record.packageName, send, record.receivedAt)
      val current = pending[card.id]
      if (current == null || send.count > videoSlots(current.message)) pending[card.id] = card
    }
    if (pending.isEmpty()) return
    val have = records.associateBy { it.id }
    val incoming = pending.values.mapNotNull { card ->
      val current = have[card.id]
      if (current != null && videoSlots(current.message) >= videoSlots(card.message)) return@mapNotNull null
      IncomingCapture(card, matchDeletionByTime = false)
    }
    if (incoming.isNotEmpty()) OtherSideNotificationStore.saveIncoming(context, incoming)
  }

  private fun cleaned(message: String): String =
    message.trim().replace(LEADING_NON_WORD, "").trimEnd('.', '…').trim()
}
