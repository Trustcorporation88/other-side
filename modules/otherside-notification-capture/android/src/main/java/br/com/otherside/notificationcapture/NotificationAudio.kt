package br.com.otherside.notificationcapture

/**
 * Áudio que veio dentro do aviso do WhatsApp.
 * O texto costuma ser só "Mensagem de voz (0:52)", sem PTT-*.opus nem AUD-*.opus.
 * O arquivo, quando existe, está no dataUri daquela linha — e some se o WhatsApp
 * atualizar o aviso. Por isso a cópia tem de acontecer na hora.
 */
internal data class IncomingAudio(
  val uri: String,
  val mimeType: String,
  val packageName: String,
  val receivedAt: Long,
  val messageId: String,
  val kind: String = PreservedAudio.KIND_AUDIO,
  val origin: String = PreservedAudio.ORIGIN_RECEIVED,
)

internal object NotificationAudio {
  fun shouldCopy(notice: ParsedNotice): Boolean {
    if (notice.dataUri.isBlank()) return false
    val mime = notice.mimeType.trim()
    if (isAudioMime(mime)) return true
    if (mime.isNotEmpty()) return false
    if (AudioAttachmentDiagnostics.mentionsAudio(notice.message)) return true
    return WhatsAppAudioPreserver.isAudio(leaf(notice.dataUri))
  }

  fun incoming(packageName: String, messageId: String, notice: ParsedNotice): IncomingAudio? {
    if (!shouldCopy(notice)) return null
    return IncomingAudio(
      uri = notice.dataUri,
      mimeType = notice.mimeType,
      packageName = packageName,
      receivedAt = notice.receivedAt,
      messageId = messageId,
    )
  }

  /** Identidade estável do anexo, sem o tamanho, para não gravar a mesma nota duas vezes. */
  fun identity(audio: IncomingAudio): String =
    "notification-audio://${audio.packageName}/${audio.messageId}"

  fun fileNameFor(displayName: String?, uri: String, mime: String, receivedAt: Long): String {
    sanitizeAudioName(displayName)?.let { return it }
    sanitizeAudioName(leaf(uri))?.let { return it }
    return "voz-$receivedAt.${extensionFor(mime)}"
  }

  fun extensionFor(mime: String): String = when (mime.substringBefore(';').trim().lowercase()) {
    "audio/mp4", "audio/m4a", "audio/aac", "audio/x-m4a" -> "m4a"
    "audio/mpeg", "audio/mp3" -> "mp3"
    "audio/amr", "audio/3gpp" -> "amr"
    "audio/wav", "audio/x-wav" -> "wav"
    else -> "opus"
  }

  private fun isAudioMime(mime: String): Boolean {
    val normalized = mime.substringBefore(';').trim().lowercase()
    return normalized.startsWith("audio/") || normalized == "application/ogg"
  }

  private fun leaf(uri: String): String =
    uri.substringBefore('?').substringAfterLast('/').substringAfterLast(':')

  private fun sanitizeAudioName(name: String?): String? {
    val cleaned = name
      ?.substringAfterLast('/')
      ?.substringAfterLast('\\')
      ?.trim()
      .orEmpty()
    if (cleaned.isEmpty() || cleaned.length > 180 || !WhatsAppAudioPreserver.isAudio(cleaned)) return null
    if (cleaned.contains("..")) return null
    return cleaned
  }
}
