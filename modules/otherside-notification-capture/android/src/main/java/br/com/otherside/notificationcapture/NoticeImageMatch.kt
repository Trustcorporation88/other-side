package br.com.otherside.notificationcapture

/** Quando procurar a foto de um aviso que veio sem o arquivo. Quem decide a dona é [NoticeImageLinker]. */
internal object NoticeImageMatch {
  /** A última tentativa cobre a janela inteira de [NoticeImageLinker.WINDOW_MS]. */
  val RETRY_DELAYS_MS = longArrayOf(1_000L, 3_000L, 15_000L, 60_000L, NoticeImageLinker.WINDOW_MS + 10_000L)

  /** Depois disto o aviso sem foto não justifica mais percorrer as pastas. */
  const val SEEK_FOR_MS = 10L * 60 * 1000
}
