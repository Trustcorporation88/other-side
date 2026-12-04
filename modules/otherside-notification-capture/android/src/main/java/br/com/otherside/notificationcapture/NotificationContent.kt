package br.com.otherside.notificationcapture

import android.app.Notification
import android.app.Person
import android.os.Build
import android.os.Bundle

internal data class MessagingLine(
  val text: String,
  val time: Long,
  val sender: String,
  val dataUri: String = "",
  val mimeType: String = "",
  /** Texto vazio: o aviso trouxe só o anexo. Não dá para descartar antes de ver os bytes. */
  val uriOnly: Boolean = false,
  /** Outros content URIs de vídeo no mesmo item (o primeiro fica em dataUri). */
  val extraVideoUris: List<Pair<String, String>> = emptyList(),
)

internal data class ParsedNotice(
  val conversation: String,
  val sender: String,
  val message: String,
  val receivedAt: Long,
  /** Horário da própria mensagem (MessagingStyle). Dá para reconhecer o mesmo item depois de apagado. */
  val matchDeletionByTime: Boolean,
  /** Prévia única, quando o WhatsApp não mandou a lista de mensagens. */
  val singleFallback: Boolean,
  /** Anexo desta linha (áudio ou vídeo), se o WhatsApp o colocou no aviso. */
  val dataUri: String = "",
  val mimeType: String = "",
  val uriOnly: Boolean = false,
  val extraVideoUris: List<Pair<String, String>> = emptyList(),
)

/**
 * Separa cada mensagem da notificação. A prévia (EXTRA_TEXT / EXTRA_BIG_TEXT) fica só
 * como reserva: no WhatsApp ela passa a "Mensagem apagada" e esconderia o resto da lista.
 */
internal object NotificationContent {
  /** WhatsApp põe o contador de não lidas no título do grupo; não pode mudar a identidade da conversa. */
  private val UNREAD_COUNT_SUFFIX = Regex(
    """[\s\u00a0]*\([\s\u00a0]*\d+[\s\u00a0]+(?:mensagens?|messages?)[\s\u00a0]*\)[\s\u00a0]*$""",
    RegexOption.IGNORE_CASE,
  )

  internal fun stableConversationTitle(raw: String): String =
    raw.trim().replace(UNREAD_COUNT_SUFFIX, "").trim()

  fun parse(
    postTime: Long,
    title: String,
    text: String,
    bigText: String,
    lines: List<String>,
    conversationTitle: String,
    messaging: List<MessagingLine>,
  ): List<ParsedNotice> {
    val trimmedTitle = stableConversationTitle(title)
    val conversation = stableConversationTitle(conversationTitle).ifBlank { trimmedTitle }
    val fromMessaging = messaging.mapNotNull { line ->
      val body = line.text.trim()
      if (conversation.isBlank()) return@mapNotNull null
      if (body.isEmpty() && !line.uriOnly) return@mapNotNull null
      val sender = line.sender.trim().ifBlank { trimmedTitle }.ifBlank { conversation }
      if (sender.isBlank()) return@mapNotNull null
      val timed = line.time > 0L
      ParsedNotice(
        conversation = conversation,
        sender = sender,
        message = body,
        receivedAt = if (timed) line.time else postTime,
        matchDeletionByTime = timed,
        singleFallback = false,
        dataUri = line.dataUri,
        mimeType = line.mimeType,
        uriOnly = line.uriOnly,
        extraVideoUris = line.extraVideoUris,
      )
    }
    if (fromMessaging.isNotEmpty()) return fromMessaging

    val message = bigText.trim().ifBlank {
      text.trim().ifBlank {
        lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
      }
    }
    if (trimmedTitle.isBlank() || message.isBlank() || isSummary(trimmedTitle, message)) return emptyList()
    return listOf(
      ParsedNotice(
        conversation = conversation.ifBlank { trimmedTitle },
        sender = trimmedTitle,
        message = message,
        receivedAt = postTime,
        matchDeletionByTime = false,
        singleFallback = true,
      ),
    )
  }

  fun idFor(packageName: String, notificationKey: String, notice: ParsedNotice): String {
    return if (notice.matchDeletionByTime) {
      NotificationFingerprint.messageIdentity(
        packageName = packageName,
        conversation = notice.conversation,
        sender = notice.sender,
        receivedAt = notice.receivedAt,
        message = notice.message,
      )
    } else {
      NotificationFingerprint.create(
        packageName = packageName,
        notificationKey = notificationKey,
        conversation = notice.conversation,
        sender = notice.sender,
        message = notice.message,
      )
    }
  }

  fun messagingLines(extras: Bundle): List<MessagingLine> =
    messageBundles(extras, Notification.EXTRA_MESSAGES).mapNotNull { lineFromBundle(it) }

  private fun messageBundles(extras: Bundle, key: String): List<Bundle> {
    val typed = if (Build.VERSION.SDK_INT >= 33) {
      runCatching { extras.getParcelableArray(key, android.os.Parcelable::class.java) }.getOrNull()
    } else {
      null
    }
    @Suppress("DEPRECATION")
    val parcels = if (typed != null && typed.isNotEmpty()) {
      typed
    } else {
      runCatching { extras.getParcelableArray(key) }.getOrNull()
    }
    return parcels?.mapNotNull { it as? Bundle }.orEmpty()
  }

  private val skipUriKeys = setOf(
    "extras",
    "sender_person",
    "person",
    "text",
    "sender",
    "time",
    "type",
    "dataMimeType",
    "mime",
    "mimeType",
    "uri",
    "dataUri",
  )

  internal fun lineFromBundle(bundle: Bundle): MessagingLine? {
    val rawText = runCatching { bundle.getCharSequence("text")?.toString() }.getOrNull()
      ?.replace("\uFFFC", "")
      ?.trim()
      .orEmpty()
    val time = runCatching { if (bundle.containsKey("time")) bundle.getLong("time") else 0L }.getOrDefault(0L)
    val sender = runCatching { bundle.getCharSequence("sender")?.toString() }.getOrNull()
      ?.trim()
      .orEmpty()
      .ifBlank { personName(bundle) }
    val nested = runCatching { bundle.getBundle("extras") }.getOrNull()
    val dataUri = readUri(bundle, "uri").ifBlank { readUri(bundle, "dataUri") }
      .ifBlank { nested?.let { readUri(it, "uri") }.orEmpty() }
      .ifBlank { nested?.let { readUri(it, "dataUri") }.orEmpty() }
    val mimeType = readMime(bundle).ifBlank { nested?.let { readMime(it) }.orEmpty() }
    val extraVideoUris = extraVideoUris(bundle, dataUri) + extraVideoUris(nested, dataUri)
    // Sem texto, a linha só existe por causa do anexo. Foto com URI segue o fluxo da foto;
    // vídeo sem legenda não pode sumir antes da cópia.
    val declaredVideo = NotificationVideo.isVideoAttachment(dataUri, mimeType) ||
      extraVideoUris.any { (uri, mime) -> NotificationVideo.isVideoAttachment(uri, mime) }
    val uriOnly = rawText.isEmpty() && (dataUri.isNotBlank() || extraVideoUris.isNotEmpty())
    val text = when {
      rawText.isNotEmpty() -> rawText
      declaredVideo -> "Vídeo"
      else -> ""
    }
    if (text.isEmpty() && !uriOnly) return null
    return MessagingLine(
      text = text,
      time = time,
      sender = sender,
      dataUri = dataUri,
      mimeType = mimeType,
      uriOnly = uriOnly && text.isEmpty(),
      extraVideoUris = extraVideoUris,
    )
  }

  private fun readMime(bundle: Bundle): String {
    val keys = listOf("type", "dataMimeType", "mime", "mimeType")
    for (key in keys) {
      val value = runCatching {
        bundle.getString(key)?.trim().orEmpty().ifBlank {
          bundle.getCharSequence(key)?.toString()?.trim().orEmpty()
        }
      }.getOrDefault("")
      if (value.isNotEmpty()) return value
    }
    return ""
  }

  private fun readUri(bundle: Bundle, key: String): String {
    val typed = runCatching {
      if (Build.VERSION.SDK_INT >= 33) {
        bundle.getParcelable(key, android.net.Uri::class.java)
      } else {
        @Suppress("DEPRECATION")
        bundle.getParcelable<android.net.Uri>(key)
      }
    }.getOrNull()
    if (typed != null && typed != android.net.Uri.EMPTY) return typed.toString().trim()
    val value = runCatching {
      @Suppress("DEPRECATION")
      bundle.get(key)
    }.getOrNull() ?: return ""
    return when (value) {
      is android.net.Uri -> value.toString()
      is CharSequence -> value.toString()
      else -> ""
    }.trim()
  }

  /**
   * Vídeo que o WhatsApp deixou no histórico do mesmo item, no mesmo horário.
   * Um vídeo antigo, de outra mensagem, não vira arquivo desta.
   */
  fun videoUriFromHistory(extras: Bundle, notice: ParsedNotice): Pair<String, String>? {
    if (notice.dataUri.isNotBlank()) return null
    if (!notice.uriOnly && !NotificationVideo.isVideoNotice(notice.message)) return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    for (bundle in messageBundles(extras, Notification.EXTRA_HISTORIC_MESSAGES)) {
      val line = lineFromBundle(bundle) ?: continue
      if (line.dataUri.isBlank()) continue
      if (line.time <= 0L || line.time != notice.receivedAt) continue
      return line.dataUri to line.mimeType
    }
    return null
  }

  private fun extraVideoUris(bundle: Bundle?, primary: String): List<Pair<String, String>> {
    if (bundle == null) return emptyList()
    val keys = runCatching { bundle.keySet().toList() }.getOrDefault(emptyList())
    val found = ArrayList<Pair<String, String>>()
    for (key in keys) {
      if (key in skipUriKeys) continue
      val uri = readUri(bundle, key)
      if (!uri.startsWith("content:") && !uri.startsWith("file:")) continue
      if (uri == primary) continue
      found.add(uri to readMime(bundle))
    }
    return found.distinctBy { it.first }
  }

  private fun leaf(uri: String): String =
    uri.substringBefore('?').substringAfterLast('/').substringAfterLast(':')

  private fun personName(bundle: Bundle): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return ""
    return try {
      @Suppress("DEPRECATION")
      val person = bundle.getParcelable("sender_person") as? Person
      person?.name?.toString()?.trim().orEmpty()
    } catch (_: RuntimeException) {
      ""
    }
  }

  internal fun isSummary(title: String, message: String): Boolean {
    val content = "$title $message".lowercase()
    val summaryMarkers = listOf(
      "new message",
      "new messages",
      "messages from",
      "checking for new messages",
      "nova mensagem",
      "novas mensagens",
      "mensagens de",
    )
    return summaryMarkers.any(content::contains)
  }
}
