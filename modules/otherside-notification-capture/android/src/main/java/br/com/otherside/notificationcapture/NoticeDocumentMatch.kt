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
  private val PAGE_SUFFIX = Regex(
    """\s*[(（•·]\s*\d+\s*(?:p[áa]ginas?|pages?)\s*[)）]?\s*$""",
    RegexOption.IGNORE_CASE,
  )
  /** Só o contador de cópia do WhatsApp: "arquivo (1).pdf", não o "-2" de "documento-2.pdf". */
  private val COPY_COUNTER = Regex("""\s*\(\d+\)$""")
  /**
   * Controles bidi/invisíveis que o WhatsApp injeta no texto do aviso
   * (diagnóstico 1.0.30: U+200E antes de "1 página" quebrava o strip do sufixo).
   * Inclui LRM/RLM, LRE/RLE/PDF/LRO/RLO e isolates LRI/RLI/FSI/PDI.
   */
  private val INVISIBLE = Regex("[\u200E\u200F\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069\u200B\uFEFF]")

  data class Notice(
    val packageName: String,
    val receivedAt: Long,
    val id: String,
    val fileName: String,
  )

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  /** Remove LRM/RLM e demais bidi invisíveis antes de parsear / comparar nomes. */
  fun stripInvisible(value: String): String = value.replace(INVISIBLE, "")

  /** Nome de arquivo limpo: sem bidi e sem sufixo " (1 página)" — mantém capitalização e extensão. */
  fun cleanFileName(name: String): String =
    stripInvisible(name).replace(PAGE_SUFFIX, "").trim()

  /** Corpo sem o "Fulano: " que o WhatsApp põe nas mensagens de grupo. */
  fun bodyOf(message: String): String {
    val latest = stripInvisible(message).lineSequence().lastOrNull()?.trim().orEmpty()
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

  /** Aviso sem o sufixo " (1 página)" / " (N pages)" — evita cartão duplicado. */
  fun messageForDedup(message: String): String {
    val body = bodyOf(message)
    if (!DOC_EMOJI.containsMatchIn(body) && !DOC_LABEL.matches(body.trim())) {
      return stripInvisible(message)
    }
    val stripped = body.replace(PAGE_SUFFIX, "").trim()
    if (stripped == body) return stripInvisible(message)
    val latest = stripInvisible(message).lineSequence().lastOrNull()?.trim().orEmpty()
    val colon = latest.indexOf(": ")
    return if (colon in 1..59 && !MEDIA_PREFIX.matches(latest.substring(0, colon).trim())) {
      latest.substring(0, colon + 2) + stripped
    } else {
      stripped
    }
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
   * Nome comparável: minúsculo, sem extensão, "_" como espaço, sem " (1)" de cópia.
   * Mantém o "-2" de nomes reais ("documento-2.pdf"); só tira contador entre parênteses.
   */
  fun normalizeName(name: String): String =
    stripInvisible(name)
      .trim()
      .lowercase(Locale.ROOT)
      .replace(PAGE_SUFFIX, "")
      .replace(Regex("""\.[a-z0-9]{1,5}$"""), "")
      .replace(COPY_COUNTER, "")
      .replace('_', ' ')
      .replace(Regex("""\s+"""), " ")
      .trim()

  fun namesMatch(left: String, right: String): Boolean {
    val a = normalizeName(left)
    val b = normalizeName(right)
    return a.isNotEmpty() && a == b
  }

  /** Extensão minúscula ("pdf") ou vazio — ignora sufixo de página / bidi. */
  fun extensionOf(name: String): String {
    val cleaned = cleanFileName(name)
    val dot = cleaned.lastIndexOf('.')
    if (dot < 0 || dot == cleaned.lastIndex) return ""
    val ext = cleaned.substring(dot + 1).lowercase(Locale.ROOT)
    // Só letras/dígitos: evita "pdf (1 página)" se o strip falhar.
    return if (ext.matches(Regex("^[a-z0-9]{1,5}$"))) ext else ""
  }

  /**
   * Mesmo documento com nome ligeiramente diferente (ex.: "documento-2.pdf" vs
   * "documento-2 (1).pdf"): mesmo stem normalizado ou um contém o outro.
   */
  fun stemsLooselyMatch(left: String, right: String): Boolean {
    if (namesMatch(left, right)) return true
    val a = normalizeName(left)
    val b = normalizeName(right)
    if (a.isEmpty() || b.isEmpty()) return false
    return a.contains(b) || b.contains(a)
  }

  /**
   * Decisão única (Diagnóstico e seek usam a mesma função).
   *
   * Nome exacto: aceita mesmo se o ficheiro for mais antigo que o aviso
   * (Diagnóstico 1902: PDF reenviado às 19:01 com mtime 17:45 — o WhatsApp
   * não volta a descarregar). Stem solto continua a exigir a janela de tempo.
   */
  data class Decision(val accepts: Boolean, val reason: String)

  fun decideHit(
    noticeFileName: String,
    hitName: String,
    hitMoment: Long,
    noticeReceivedAt: Long,
    sameAccount: Boolean,
  ): Decision {
    if (!sameAccount) return Decision(false, "account_mismatch")
    val noticeExt = extensionOf(noticeFileName)
    val hitExt = extensionOf(hitName)
    if (noticeExt.isNotEmpty() && hitExt.isNotEmpty() && noticeExt != hitExt) {
      return Decision(false, "ext_mismatch")
    }
    if (namesMatch(noticeFileName, hitName)) return Decision(true, "ok")
    if (!stemsLooselyMatch(noticeFileName, hitName)) return Decision(false, "name_mismatch")
    val delta = hitMoment - noticeReceivedAt
    if (delta < -BEFORE_MS || delta > LATER_AFTER_MS) return Decision(false, "time_window")
    return Decision(true, "ok_stem")
  }

  fun acceptsHit(
    noticeFileName: String,
    hitName: String,
    hitMoment: Long,
    noticeReceivedAt: Long,
    sameAccount: Boolean,
  ): Boolean = decideHit(
    noticeFileName,
    hitName,
    hitMoment,
    noticeReceivedAt,
    sameAccount,
  ).accepts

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
