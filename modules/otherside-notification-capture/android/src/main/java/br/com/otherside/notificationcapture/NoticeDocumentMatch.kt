package br.com.otherside.notificationcapture

import java.util.Locale

/**
 * O aviso citou um documento ("📄 Boleto 11_2026.pdf" ou "Fulano: 📄 …") e o arquivo
 * ainda não está no índice. Procuramos pelo nome nas pastas do WhatsApp, em Download
 * e no MediaStore. Sem arquivo nessa janela, o cartão diz se ainda pode baixar ou
 * se não achamos.
 */
internal object NoticeDocumentMatch {
  const val BEFORE_MS = 2L * 60 * 1000
  /** Alinhado ao DOCUMENT_AFTER_MS do JS: download ao abrir o chat pode demorar dias. */
  const val LATER_AFTER_MS = 7L * 24 * 60 * 60 * 1000
  val RETRY_DELAYS_MS = longArrayOf(
    15_000L,
    2L * 60 * 1000,
    10L * 60 * 1000,
    30L * 60 * 1000,
    2L * 60 * 60 * 1000,
    6L * 60 * 60 * 1000,
    LATER_AFTER_MS,
  )

  const val STATUS_NOT_DOWNLOADED = "document_not_downloaded"
  const val STATUS_NOT_FOUND = "document_not_found"

  private val DOC_EMOJI = Regex("[\uD83D\uDCC4\uD83D\uDCCE\uD83D\uDCD1]")
  private val DOC_LABEL = Regex("^(?:documento|document)$", RegexOption.IGNORE_CASE)
  private val MEDIA_PREFIX = Regex(
    "^(?:foto|imagem|photo|image|v[ií]deo|[áa]udio|mensagem de voz|nota de voz|documento|document)$",
    RegexOption.IGNORE_CASE,
  )
  private val PAGE_SUFFIX = Regex("""\s*[(•·]\s*\d+\s*(?:p[áa]ginas?|pages?)\)?\s*$""", RegexOption.IGNORE_CASE)

  data class Notice(
    val packageName: String,
    val receivedAt: Long,
    val id: String,
    val fileName: String,
  )

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  /** Corpo sem o "Fulano: " que o WhatsApp põe nas mensagens de grupo. */
  fun bodyOf(message: String): String {
    val latest = message.lineSequence().lastOrNull()?.trim().orEmpty()
    if (latest.isEmpty()) return ""
    val colon = latest.indexOf(": ")
    if (colon in 1..59) {
      val before = latest.substring(0, colon).trim()
      if (!MEDIA_PREFIX.matches(before)) {
        return latest.substring(colon + 2).trim()
      }
    }
    return latest
  }

  /** Nome do arquivo no aviso ("📄 Contrato.pdf"), se houver. */
  fun fileNameFromMessage(message: String): String? {
    val body = bodyOf(message)
    val match = DOC_EMOJI.find(body) ?: return null
    val name = body
      .substring(match.range.last + 1)
      .replace(PAGE_SUFFIX, "")
      .trim()
    if (name.isEmpty() || DOC_LABEL.matches(name)) return null
    return name
  }

  /**
   * Nome comparável: minúsculo, sem extensão, "_" como espaço, sem "(1)"/"-1" de cópia.
   * Assim "Boleto 11_2026.pdf" e "Boleto_11_2026.pdf" batem.
   */
  fun normalizeName(name: String): String =
    name
      .trim()
      .lowercase(Locale.ROOT)
      .replace(Regex("""\.[a-z0-9]{1,5}$"""), "")
      .replace(Regex("""\s*(?:\(\d+\)|-\d)$"""), "")
      .replace('_', ' ')
      .replace(Regex("""\s+"""), " ")
      .trim()

  fun namesMatch(left: String, right: String): Boolean {
    val a = normalizeName(left)
    val b = normalizeName(right)
    return a.isNotEmpty() && a == b
  }

  fun reason(canSearch: Boolean, folderReadable: Boolean, now: Long, receivedAt: Long): String {
    if (!canSearch && !folderReadable) return STATUS_NOT_DOWNLOADED
    if (now <= receivedAt + LATER_AFTER_MS) return STATUS_NOT_DOWNLOADED
    if (!folderReadable) return STATUS_NOT_FOUND
    return STATUS_NOT_FOUND
  }

  fun needsLookup(audioStatus: String, documentNotice: Boolean, receivedAt: Long, now: Long): Boolean {
    if (!documentNotice || audioStatus == AudioAttachmentDiagnostics.SAVED) return false
    if (audioStatus == STATUS_NOT_FOUND) return false
    return now <= receivedAt + LATER_AFTER_MS + 24L * 60 * 60 * 1000
  }

  fun replaceStatus(current: String, next: String): Boolean {
    if (current == next || current == AudioAttachmentDiagnostics.SAVED) return false
    if (next == AudioAttachmentDiagnostics.SAVED) return true
    return current == AudioAttachmentDiagnostics.NOT_PROVIDED ||
      current == AudioAttachmentDiagnostics.NOT_APPLICABLE ||
      current.isEmpty() ||
      current == STATUS_NOT_DOWNLOADED ||
      current == STATUS_NOT_FOUND
  }
}
