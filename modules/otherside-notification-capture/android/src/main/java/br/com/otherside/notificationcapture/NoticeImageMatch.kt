package br.com.otherside.notificationcapture

/**
 * Aviso de foto sem URI ("📷 Enviou uma foto"): o arquivo chega na pasta / MediaStore
 * e precisa ser carimbado no cartão pelo horário e pela conta (WhatsApp vs Business).
 * Espelha o fluxo de documentos; sem nome de arquivo no texto.
 */
internal object NoticeImageMatch {
  const val BEFORE_MS = 2L * 60 * 1000
  /** Alinhado ao MEDIA_PRESERVE_AFTER_MS do JS. */
  const val LATER_AFTER_MS = 6L * 60 * 60 * 1000
  val RETRY_DELAYS_MS = longArrayOf(
    3_000L,
    15_000L,
    60_000L,
    5L * 60 * 1000,
    30L * 60 * 1000,
    2L * 60 * 60 * 1000,
    LATER_AFTER_MS,
  )

  data class Notice(
    val packageName: String,
    val receivedAt: Long,
    val id: String,
  )

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  fun acceptsHit(
    hitMoment: Long,
    noticeReceivedAt: Long,
    sameAccount: Boolean,
  ): Boolean {
    if (!sameAccount) return false
    val delta = hitMoment - noticeReceivedAt
    return delta >= -BEFORE_MS && delta <= LATER_AFTER_MS
  }

  fun needsLookup(audioStatus: String, imageNotice: Boolean, receivedAt: Long, now: Long): Boolean {
    if (!imageNotice || audioStatus == AudioAttachmentDiagnostics.SAVED) return false
    return now <= receivedAt + LATER_AFTER_MS + 24L * 60 * 60 * 1000
  }
}
