package br.com.otherside.notificationcapture

import java.util.Locale

/**
 * O aviso falou de um vídeo, mas não trouxe o arquivo.
 * Quem recebeu: o vídeo baixado, fora de Enviados. Quem enviou: a pasta Enviados,
 * na mesma conta e no horário do aviso. Vários vídeos no mesmo aviso pegam vários arquivos.
 * Sem arquivo nessa janela, não inventamos.
 *
 * A janela é de 2 minutos antes do aviso até 6 horas depois. Tentamos de novo
 * enquanto ela não fecha. Sem arquivo nessa janela, não inventamos.
 */
internal object NoticeVideoMatch {
  const val BEFORE_MS = 2L * 60 * 1000
  const val AFTER_MS = 30L * 60 * 1000
  const val LATER_AFTER_MS = 6L * 60 * 60 * 1000
  val RETRY_DELAYS_MS = longArrayOf(
    15_000L,
    2L * 60 * 1000,
    10L * 60 * 1000,
    30L * 60 * 1000,
    2L * 60 * 60 * 1000,
    LATER_AFTER_MS,
  )

  const val STATUS_NO_PERMISSION = "video_no_permission"
  const val STATUS_NOT_DOWNLOADED = "video_not_downloaded"
  const val STATUS_NOT_FOUND = "video_not_found"

  /** Acesso a vídeos do MediaStore. "Algumas fotos" no Android 14 não entra. */
  enum class VideoAccess { NONE, PARTIAL, FULL }

  data class Notice(
    val packageName: String,
    val receivedAt: Long,
    val id: String,
    val outgoing: Boolean = false,
    val slots: Int = 1,
  )

  data class Candidate(val path: String, val modifiedAt: Long, val sizeBytes: Long)

  fun accountOf(packageName: String): String =
    if (packageName == "com.whatsapp.w4b") "com.whatsapp.w4b" else "com.whatsapp"

  fun accepts(noticePackage: String, path: String): Boolean =
    accepts(Notice(noticePackage, 0L, ""), path)

  /** Recebido fica fora de Enviados. Enviado só entra em Enviados, na mesma conta. */
  fun accepts(notice: Notice, path: String): Boolean {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    if (!WhatsAppAudioPreserver.isVideo(name)) return false
    val sent = WhatsAppAudioPreserver.originOf(path) == PreservedAudio.ORIGIN_SENT
    if (sent != notice.outgoing) return false
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    if (!lower.contains("whatsapp video")) return false
    return WhatsAppAudioPreserver.packageOf(path) == accountOf(notice.packageName)
  }

  /**
   * Cada aviso fica com até `slots` arquivos, e cada arquivo com um aviso.
   * Empate: o arquivo de depois do aviso ganha do arquivo de antes.
   */
  fun assign(
    notices: List<Notice>,
    candidates: List<Candidate>,
    afterMs: Long = AFTER_MS,
  ): List<Pair<Notice, Candidate>> {
    data class Scored(val notice: Notice, val candidate: Candidate, val cost: Long)

    val scored = ArrayList<Scored>()
    for (notice in notices) {
      for (candidate in candidates) {
        if (candidate.sizeBytes <= 0L) continue
        if (!accepts(notice, candidate.path)) continue
        val delta = candidate.modifiedAt - notice.receivedAt
        if (delta < -BEFORE_MS || delta > afterMs) continue
        val cost = if (delta >= 0) delta else -delta * 2
        scored.add(Scored(notice, candidate, cost))
      }
    }
    scored.sortWith(compareBy<Scored> { it.cost }.thenBy { it.candidate.path })
    val usedCounts = HashMap<String, Int>()
    val usedPaths = HashSet<String>()
    val chosen = ArrayList<Pair<Notice, Candidate>>()
    for (item in scored) {
      val slots = item.notice.slots.coerceAtLeast(1)
      val used = usedCounts[item.notice.id] ?: 0
      if (used >= slots || !usedPaths.add(item.candidate.path)) continue
      usedCounts[item.notice.id] = used + 1
      chosen.add(item.notice to item.candidate)
    }
    return chosen
  }

  /**
   * Horário do arquivo que cai na janela. Data de modificação antiga com data de
   * entrada recente (o WhatsApp preserva o horário de quem enviou) usa a entrada.
   * Devolve 0 quando nenhum carimbo cabe na janela.
   */
  fun observedAt(noticeAt: Long, stamps: LongArray, beforeMs: Long = BEFORE_MS, afterMs: Long = AFTER_MS): Long {
    var best = 0L
    var bestCost = Long.MAX_VALUE
    for (stamp in stamps) {
      if (stamp <= 0L) continue
      val delta = stamp - noticeAt
      if (delta < -beforeMs || delta > afterMs) continue
      val cost = if (delta >= 0) delta else -delta * 2
      if (cost < bestCost) {
        bestCost = cost
        best = stamp
      }
    }
    return best
  }

  fun bestStamp(noticeTimes: LongArray, stamps: LongArray, beforeMs: Long, afterMs: Long): Long {
    var best = 0L
    var bestCost = Long.MAX_VALUE
    for (noticeAt in noticeTimes) {
      val stamp = observedAt(noticeAt, stamps, beforeMs, afterMs)
      if (stamp <= 0L) continue
      val delta = stamp - noticeAt
      val cost = if (delta >= 0) delta else -delta * 2
      if (cost < bestCost) {
        bestCost = cost
        best = stamp
      }
    }
    return best
  }

  /** Todos os arquivos, ou leitura de vídeo inteira. Fotos selecionadas não bastam. */
  fun canSearchVideos(allFiles: Boolean, access: VideoAccess): Boolean =
    allFiles || access == VideoAccess.FULL

  /**
   * Sem leitura, o cartão pede permissão. Com leitura e janela aberta, o arquivo
   * ainda pode chegar. Janela fechada sem achar nada: não encontrado, ou falta de
   * permissão se a pasta do WhatsApp em si não abriu.
   */
  fun reason(canSearch: Boolean, folderReadable: Boolean, now: Long, receivedAt: Long): String {
    if (!canSearch) return STATUS_NO_PERMISSION
    if (now <= receivedAt + LATER_AFTER_MS) return STATUS_NOT_DOWNLOADED
    if (!folderReadable) return STATUS_NO_PERMISSION
    return STATUS_NOT_FOUND
  }

  fun needsLookup(audioStatus: String, videoNotice: Boolean, receivedAt: Long, now: Long): Boolean {
    if (!videoNotice || audioStatus == AudioAttachmentDiagnostics.SAVED) return false
    if (audioStatus == STATUS_NOT_FOUND) return false
    return now <= receivedAt + 48L * 60 * 60 * 1000
  }

  /** Um aviso salvo não volta para "não achei". O texto de leitura bloqueada também fica. */
  fun replaceStatus(current: String, next: String): Boolean {
    if (current == next || current == AudioAttachmentDiagnostics.SAVED) return false
    if (next == AudioAttachmentDiagnostics.SAVED) return true
    return current == AudioAttachmentDiagnostics.NOT_PROVIDED ||
      current == AudioAttachmentDiagnostics.NOT_APPLICABLE ||
      current.isEmpty() ||
      current == STATUS_NO_PERMISSION ||
      current == STATUS_NOT_DOWNLOADED ||
      current == STATUS_NOT_FOUND
  }
}
