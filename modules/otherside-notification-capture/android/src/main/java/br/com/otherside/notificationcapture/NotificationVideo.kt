package br.com.otherside.notificationcapture

import java.security.MessageDigest
import java.util.Locale

/**
 * Vídeo que veio dentro do aviso do WhatsApp ou do WhatsApp Business.
 * "📷 Enviou 4 vídeos" pode ser só texto. Cada linha com arquivo de vídeo
 * é uma cópia. Sem arquivo, não inventamos o vídeo.
 */
internal object NotificationVideo {
  private val VIDEO_EMOJI = Regex("[\uD83C\uDFA5\uD83D\uDCF9\uD83C\uDFAC]")
  private val VIDEO_LINE = Regex(
    "^(?:enviou\\s+)?(?:(?:um|uma|\\d+)\\s+)?v[ií]deos?(?:\\s*\\(\\d{1,2}:\\d{2}\\))?$",
    RegexOption.IGNORE_CASE,
  )

  fun isVideoNotice(text: String): Boolean {
    val latest = text.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty()) return false
    val colon = latest.indexOf(": ")
    val body = if (colon in 1..59) latest.substring(colon + 2).trim() else latest
    return looksLikeVideo(body)
  }

  /** Dá para copiar esta linha agora. Mime de imagem (miniatura) não vira vídeo. */
  fun shouldCopy(notice: ParsedNotice): Boolean {
    if (notice.dataUri.isBlank()) return false
    val mime = notice.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    if (mime.startsWith("video/")) return true
    if (mime.isNotEmpty()) return false
    if (isVideoNotice(notice.message)) return true
    return WhatsAppAudioPreserver.isVideo(leaf(notice.dataUri))
  }

  fun isVideoAttachment(uri: String, mime: String): Boolean {
    if (uri.isBlank()) return false
    val normalized = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
    if (normalized.startsWith("video/")) return true
    if (normalized.isNotEmpty()) return false
    return WhatsAppAudioPreserver.isVideo(leaf(uri))
  }

  fun incoming(packageName: String, messageId: String, notice: ParsedNotice): IncomingAudio? {
    if (!shouldCopy(notice)) return null
    return IncomingAudio(
      uri = notice.dataUri,
      mimeType = notice.mimeType,
      packageName = packageName,
      receivedAt = notice.receivedAt,
      messageId = messageId,
      kind = PreservedAudio.KIND_VIDEO,
    )
  }

  /**
   * Cada arquivo do mesmo aviso tem a própria identidade. Uma atualização sem
   * anexo não reutiliza esta chave, então a cópia já gravada não é apagada.
   */
  fun identity(video: IncomingAudio): String =
    "notification-video://${video.packageName}/${video.messageId}/${uriKey(video.uri)}"

  fun fileNameFor(displayName: String?, uri: String, mime: String, receivedAt: Long): String {
    sanitizeVideoName(displayName)?.let { return it }
    sanitizeVideoName(leaf(uri))?.let { return it }
    return "video-$receivedAt-${uriKey(uri)}.${extensionFor(mime)}"
  }

  fun extensionFor(mime: String): String = when (mime.substringBefore(';').trim().lowercase(Locale.ROOT)) {
    "video/webm" -> "webm"
    "video/x-matroska" -> "mkv"
    "video/quicktime" -> "mov"
    "video/3gpp", "video/3gp" -> "3gp"
    "video/x-m4v" -> "m4v"
    else -> "mp4"
  }

  fun uriKey(uri: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(uri.toByteArray(Charsets.UTF_8))
    return digest.take(6).joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
  }

  private fun looksLikeVideo(body: String): Boolean {
    if (body.isEmpty()) return false
    if (VIDEO_EMOJI.containsMatchIn(body)) return true
    val plain = body
      .replace(Regex("[^\\p{L}\\p{N}()\\s]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    return plain.isNotEmpty() && VIDEO_LINE.matches(plain)
  }

  private fun leaf(uri: String): String =
    uri.substringBefore('?').substringAfterLast('/').substringAfterLast(':')

  private fun sanitizeVideoName(name: String?): String? {
    val cleaned = name
      ?.substringAfterLast('/')
      ?.substringAfterLast('\\')
      ?.trim()
      .orEmpty()
    if (cleaned.isEmpty() || cleaned.length > 180 || !WhatsAppAudioPreserver.isVideo(cleaned)) return null
    if (cleaned.contains("..")) return null
    return cleaned
  }
}
