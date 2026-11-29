package br.com.otherside.notificationcapture

import java.util.Locale

/**
 * O aviso disse que chegou um vídeo, mas não trouxe o arquivo.
 * Procuramos o vídeo que o WhatsApp já baixou: mesma conta, fora de Enviados,
 * o mais próximo do horário do aviso. Sem arquivo nessa janela, não inventamos.
 */
internal object NoticeVideoMatch {
  const val BEFORE_MS = 2L * 60 * 1000
  const val AFTER_MS = 30L * 60 * 1000

  data class Notice(val packageName: String, val receivedAt: Long, val id: String)

  data class Candidate(val path: String, val modifiedAt: Long, val sizeBytes: Long)

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  fun accepts(noticePackage: String, path: String): Boolean {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    if (!WhatsAppAudioPreserver.isVideo(name)) return false
    if (WhatsAppAudioPreserver.originOf(path) == PreservedAudio.ORIGIN_SENT) return false
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    if (!lower.contains("whatsapp video")) return false
    return WhatsAppAudioPreserver.packageOf(path) == accountOf(noticePackage)
  }

  /**
   * Cada aviso fica com no máximo um arquivo, e cada arquivo com um aviso.
   * Empate: o arquivo de depois do aviso ganha do arquivo de antes.
   */
  fun assign(notices: List<Notice>, candidates: List<Candidate>): List<Pair<Notice, Candidate>> {
    data class Scored(val notice: Notice, val candidate: Candidate, val cost: Long)

    val scored = ArrayList<Scored>()
    for (notice in notices) {
      for (candidate in candidates) {
        if (candidate.sizeBytes <= 0L) continue
        if (!accepts(notice.packageName, candidate.path)) continue
        val delta = candidate.modifiedAt - notice.receivedAt
        if (delta < -BEFORE_MS || delta > AFTER_MS) continue
        val cost = if (delta >= 0) delta else -delta * 2
        scored.add(Scored(notice, candidate, cost))
      }
    }
    scored.sortWith(compareBy<Scored> { it.cost }.thenBy { it.candidate.path })
    val usedNotices = HashSet<String>()
    val usedPaths = HashSet<String>()
    val chosen = ArrayList<Pair<Notice, Candidate>>()
    for (item in scored) {
      if (!usedNotices.add(item.notice.id) || !usedPaths.add(item.candidate.path)) continue
      chosen.add(item.notice to item.candidate)
    }
    return chosen
  }
}
