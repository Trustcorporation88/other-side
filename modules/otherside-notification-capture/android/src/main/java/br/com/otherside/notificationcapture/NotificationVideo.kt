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
    "^(?:(?:enviou|sent)\\s+)?(?:(?:um|uma|a|an|\\d+)\\s+)?v[ií]deos?(?:\\s*\\(?\\d{1,2}:\\d{2}(?::\\d{2})?\\)?)?$",
    RegexOption.IGNORE_CASE,
  )
  private val VIDEO_CAPTION = Regex("^v[ií]deo:\\s+\\S.*$", RegexOption.IGNORE_CASE)
  private val PHOTO_EMOJI = Regex("[\uD83D\uDCF7\uD83D\uDCF8]")
  private val PHOTO_LINE = Regex(
    "^(?:(?:enviou|sent)\\s+)?(?:(?:um|uma|a|an|\\d+)\\s+)?(?:fotos?|imagens?|photos?|images?)$",
    RegexOption.IGNORE_CASE,
  )
  private val STICKER_LINE = Regex(
    "^(?:(?:enviou|sent)\\s+)?(?:(?:um|uma|a|an|\\d+)\\s+)?(?:figurinhas?|stickers?)$",
    RegexOption.IGNORE_CASE,
  )
  private val DOC_EMOJI = Regex("[\uD83D\uDCC4\uD83D\uDCCE]")
  private val DOC_LINE = Regex("^(?:documento|document)$", RegexOption.IGNORE_CASE)

  fun isVideoNotice(text: String): Boolean {
    val latest = text.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty()) return false
    val colon = latest.indexOf(": ")
    val body = if (colon in 1..59 && !VIDEO_CAPTION.matches(latest)) latest.substring(colon + 2).trim() else latest
    return looksLikeVideo(body)
  }

  fun isImageNotice(text: String): Boolean {
    val latest = text.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty() || isVideoNotice(latest)) return false
    val colon = latest.indexOf(": ")
    val body = if (colon in 1..59) latest.substring(colon + 2).trim() else latest
    if (body.isEmpty()) return false
    if (body.lowercase(Locale.ROOT).contains("visualização única") || body.lowercase(Locale.ROOT).contains("view once")) {
      return false
    }
    if (PHOTO_EMOJI.containsMatchIn(body)) return true
    val plain = body
      .replace("\uFFFC", "")
      .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    return plain.isNotEmpty() && PHOTO_LINE.matches(plain)
  }

  /** Figurinha não é foto: não classifica como imagem e não busca JPEG na pasta. */
  fun isStickerNotice(text: String): Boolean {
    val latest = text.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty() || isVideoNotice(latest)) return false
    val colon = latest.indexOf(": ")
    val body = if (colon in 1..59) latest.substring(colon + 2).trim() else latest
    if (body.isEmpty()) return false
    val plain = body
      .replace("\uFFFC", "")
      .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    return plain.isNotEmpty() && STICKER_LINE.matches(plain)
  }

  fun isDocumentNotice(text: String): Boolean {
    val latest = text.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty()) return false
    val colon = latest.indexOf(": ")
    val body = if (colon in 1..59) latest.substring(colon + 2).trim() else latest
    if (DOC_EMOJI.containsMatchIn(body)) return true
    return DOC_LINE.matches(body.trim())
  }

  /**
   * Mime já diz que é vídeo, ou o nome do arquivo é de vídeo. Miniatura com tipo de imagem
   * fica de fora daqui: o leitor abre o URI e só grava se os bytes forem de vídeo.
   */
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

  /** Linha sem texto e sem arquivo de vídeo não vira um cartão "Vídeo". */
  fun keepAfterRead(notice: ParsedNotice, savedVideo: Boolean): ParsedNotice? {
    if (notice.uriOnly && notice.message.isBlank() && !savedVideo) return null
    if (notice.message.isNotBlank()) return notice
    return notice.copy(message = "Vídeo")
  }

  /**
   * Preserva fotos e notas de voz que chegaram só com URI (sem texto no MessagingStyle)
   * sem criar cartões vazios para miniaturas extras ao lado de outra linha com texto.
   */
  fun keepAfterMediaRead(
    notice: ParsedNotice,
    savedVideo: Boolean,
    copiedAudio: Boolean,
    hasOtherTextLines: Boolean,
    fallbackText: String,
  ): ParsedNotice? {
    if (savedVideo) {
      return if (notice.message.isNotBlank()) notice else notice.copy(message = "Vídeo")
    }
    if (copiedAudio) {
      return if (notice.message.isNotBlank()) notice else notice.copy(message = "Mensagem de voz")
    }
    if (!notice.uriOnly || notice.message.isNotBlank()) {
      return notice
    }
    if (hasOtherTextLines) {
      return null
    }
    val cleanedFallback = fallbackText.trim()
    if (cleanedFallback.isNotEmpty() && !NotificationContent.isSummary("", cleanedFallback)) {
      return notice.copy(message = cleanedFallback)
    }
    val mime = notice.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    return when {
      mime.startsWith("image/") -> notice.copy(message = "📷 Foto")
      mime.startsWith("audio/") || mime == "application/ogg" -> notice.copy(message = "Mensagem de voz")
      else -> null
    }
  }

  fun imageBytes(header: ByteArray): Boolean {
    if (header.size >= 3 && header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
      return true
    }
    if (header.size >= 8 && header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte()) {
      return true
    }
    if (header.size >= 6 && header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte()) {
      return true
    }
    if (header.size >= 12 &&
      header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() &&
      header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() && header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
    ) {
      return true
    }
    return false
  }

  fun videoBytes(header: ByteArray): Boolean {
    if (header.size >= 12) {
      val brand = header.copyOfRange(4, 8).toString(Charsets.US_ASCII)
      if (brand == "ftyp") return true
    }
    return header.size >= 4 &&
      header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
      header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
  }

  private fun looksLikeVideo(body: String): Boolean {
    if (body.isEmpty()) return false
    if (VIDEO_EMOJI.containsMatchIn(body)) return true
    if (VIDEO_CAPTION.matches(body)) return true
    val plain = body
      .replace("\uFFFC", "")
      .replace(Regex("[^\\p{L}\\p{N}():\\s]"), " ")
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
