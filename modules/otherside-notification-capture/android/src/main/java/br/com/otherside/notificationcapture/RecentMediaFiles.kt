package br.com.otherside.notificationcapture

import java.io.File
import java.util.PriorityQueue

/**
 * Lista os N arquivos mais recentes sem materializar a árvore inteira em memória.
 * `walkTopDown().sortedByDescending` em pastas WhatsApp Images (milhares de fotos)
 * estourava memória / matava o worker no Android 17 — e o Diagnóstico cortava no meio.
 */
internal object RecentMediaFiles {
  const val DEFAULT_LIMIT = 15
  const val DEFAULT_MAX_VISIT = 6_000
  const val RECOVERY_MAX_VISIT_PER_ROOT = 4_000

  /**
   * Min-heap dos [limit] mais novos. Para após [maxVisit] entradas visitadas
   * (arquivos e pastas contam no walk). Falhas de I/O em um nó são ignoradas.
   */
  fun newest(
    root: File,
    limit: Int = DEFAULT_LIMIT,
    maxVisit: Int = DEFAULT_MAX_VISIT,
    accept: (File) -> Boolean = { it.isFile && it.length() > 0L },
  ): NewestResult {
    if (!root.isDirectory) return NewestResult(emptyList(), visited = 0, truncated = false, error = null)
    val heap = PriorityQueue<File>(limit + 1, compareBy { it.lastModified() })
    var visited = 0
    var truncated = false
    var error: String? = null
    try {
      val walk = root.walkTopDown().onFail { _, _ -> /* FUSE/Android 17: nó ilegível */ }
      val iterator = walk.iterator()
      while (iterator.hasNext()) {
        if (visited >= maxVisit) {
          truncated = true
          break
        }
        val node = try {
          iterator.next()
        } catch (errorThrown: Throwable) {
          error = formatError(errorThrown)
          truncated = true
          break
        }
        visited += 1
        if (!accept(node)) continue
        try {
          if (heap.size < limit) {
            heap.add(node)
          } else {
            val oldest = heap.peek()
            if (oldest != null && node.lastModified() > oldest.lastModified()) {
              heap.poll()
              heap.add(node)
            }
          }
        } catch (errorThrown: Throwable) {
          // lastModified / compare em FUSE pode falhar num arquivo; segue.
          if (error == null) error = formatError(errorThrown)
        }
      }
    } catch (errorThrown: Throwable) {
      error = formatError(errorThrown)
      truncated = true
    }
    val sorted = heap.sortedByDescending { runCatching { it.lastModified() }.getOrDefault(0L) }
    return NewestResult(sorted, visited = visited, truncated = truncated, error = error)
  }

  fun formatError(error: Throwable): String {
    val head = "${error.javaClass.name}: ${error.message ?: ""}".trim()
    val frames = error.stackTrace.take(6).joinToString(" | ") { it.toString() }
    return if (frames.isEmpty()) head else "$head :: $frames"
  }

  data class NewestResult(
    val files: List<File>,
    val visited: Int,
    val truncated: Boolean,
    val error: String?,
  )
}
