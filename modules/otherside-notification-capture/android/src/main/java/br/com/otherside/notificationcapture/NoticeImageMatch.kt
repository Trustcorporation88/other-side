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

  data class Decision(val accepts: Boolean, val reason: String)

  fun decideHit(
    hitMoment: Long,
    noticeReceivedAt: Long,
    sameAccount: Boolean,
  ): Decision {
    if (!sameAccount) return Decision(false, "account_mismatch")
    val delta = hitMoment - noticeReceivedAt
    if (delta < -BEFORE_MS || delta > LATER_AFTER_MS) return Decision(false, "time_window")
    return Decision(true, "ok")
  }

  fun acceptsHit(
    hitMoment: Long,
    noticeReceivedAt: Long,
    sameAccount: Boolean,
  ): Boolean = decideHit(hitMoment, noticeReceivedAt, sameAccount).accepts

  /**
   * Horário real do arquivo. `preservedAt` e um `originalModifiedAt` reescrito
   * pelo carimbo não entram nesta conta.
   */
  fun realFileTime(fileModifiedAt: Long, originalModifiedAt: Long): Long =
    if (fileModifiedAt > 0L) fileModifiedAt else originalModifiedAt

  fun needsLookup(audioStatus: String, imageNotice: Boolean, receivedAt: Long, now: Long): Boolean {
    if (!imageNotice || audioStatus == AudioAttachmentDiagnostics.SAVED) return false
    return now <= receivedAt + LATER_AFTER_MS + 24L * 60 * 60 * 1000
  }
}
