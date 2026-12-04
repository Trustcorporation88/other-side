package br.com.otherside.notificationcapture

import android.content.Context
import org.json.JSONArray

/**
 * Mensagens que saíram do histórico local (teto 200/conta) e ainda não foram confirmadas no Drive.
 * Não entram em [OtherSideNotificationStore.getAll]; só somem daqui depois do upload do mensagens.json.
 */
internal object MessageOverflowStore {
  private const val PREFS_NAME = "otherside_notification_capture"
  private const val OVERFLOW_KEY = "overflow_records"
  private val lock = Any()

  fun append(context: Context, notices: List<CapturedNotification>) {
    if (notices.isEmpty()) return
    synchronized(lock) {
      val merged = ArrayList<CapturedNotification>()
      val seen = HashSet<String>()
      for (item in readAll(context)) {
        if (seen.add(item.id)) merged.add(item)
      }
      for (notice in notices) {
        val normalized = GroupUnreadConversation.normalize(notice)
        if (seen.add(normalized.id)) merged.add(normalized)
      }
      write(context, merged)
    }
  }

  fun readAll(context: Context): List<CapturedNotification> = synchronized(lock) {
    val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .getString(OVERFLOW_KEY, "[]") ?: "[]"
    val parsed = try {
      JSONArray(raw)
    } catch (_: Exception) {
      JSONArray()
    }
    buildList {
      for (index in 0 until parsed.length()) {
        parsed.optJSONObject(index)?.let { add(CapturedNotification.fromJson(it)) }
      }
    }
  }

  fun count(context: Context): Int = synchronized(lock) {
    readAll(context).size
  }

  fun removeIds(context: Context, ids: Collection<String>) {
    if (ids.isEmpty()) return
    val drop = ids.filter { it.isNotBlank() }.toSet()
    if (drop.isEmpty()) return
    synchronized(lock) {
      val kept = readAll(context).filter { it.id !in drop }
      write(context, kept)
    }
  }

  internal fun clearForTests(context: Context) {
    synchronized(lock) {
      context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .remove(OVERFLOW_KEY)
        .apply()
    }
  }

  private fun write(context: Context, notices: List<CapturedNotification>) {
    val json = JSONArray()
    notices.forEach { json.put(it.toJson()) }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(OVERFLOW_KEY, json.toString())
      .apply()
  }
}