package br.com.otherside.notificationcapture

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal data class CapturedNotification(
  val id: String,
  val conversation: String,
  val sender: String,
  val message: String,
  val receivedAt: Long,
  val packageName: String,
  val isDemo: Boolean,
  val audioStatus: String = AudioAttachmentDiagnostics.NOT_APPLICABLE,
  val deleted: Boolean = false,
  /** Falso quando o único texto que o WhatsApp entregou foi o aviso de mensagem apagada. */
  val textPreserved: Boolean = true,
  /** "video" quando o aviso trouxe um anexo de vídeo, mesmo que a legenda não diga isso. */
  val attachmentKind: String = "",
  /** Aviso do próprio WhatsApp (envio ou download). Fica gravado e some da lista. */
  val systemProgress: Boolean = false,
  /** Vídeo que esta conta enviou. A busca usa a pasta Enviados. */
  val outgoing: Boolean = false,
  /** Quando o aviso apareceu neste aparelho. A mensagem pode ser bem mais antiga (celular sem internet). */
  val seenAt: Long = 0L,
  /** Prévia sem o horário da mensagem. Some quando a mensagem original está guardada. */
  val summaryCopy: Boolean = false,
) {
  fun toMap(): Map<String, Any> = mapOf(
    "id" to id,
    "conversation" to conversation,
    "sender" to sender,
    "message" to message,
    "receivedAt" to receivedAt,
    "packageName" to packageName,
    "isDemo" to isDemo,
    "audioStatus" to audioStatus,
    "deleted" to deleted,
    "textPreserved" to textPreserved,
    "attachmentKind" to attachmentKind,
    "systemProgress" to systemProgress,
    "outgoing" to outgoing,
    "seenAt" to seenAt,
  )

  fun toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("conversation", conversation)
    put("sender", sender)
    put("message", message)
    put("receivedAt", receivedAt)
    put("packageName", packageName)
    put("isDemo", isDemo)
    put("audioStatus", audioStatus)
    put("deleted", deleted)
    put("textPreserved", textPreserved)
    put("attachmentKind", attachmentKind)
    put("systemProgress", systemProgress)
    put("outgoing", outgoing)
    if (seenAt > 0L) put("seenAt", seenAt)
    if (summaryCopy) put("summaryCopy", true)
  }

  companion object {
    fun fromJson(json: JSONObject): CapturedNotification = CapturedNotification(
      id = json.optString("id"),
      conversation = json.optString("conversation"),
      sender = json.optString("sender"),
      message = json.optString("message"),
      receivedAt = json.optLong("receivedAt"),
      packageName = json.optString("packageName"),
      isDemo = json.optBoolean("isDemo", false),
      audioStatus = json.optString("audioStatus", AudioAttachmentDiagnostics.NOT_APPLICABLE),
      deleted = json.optBoolean("deleted", false),
      textPreserved = if (json.has("textPreserved")) {
        json.optBoolean("textPreserved", true)
      } else {
        !DeletedMessage.isPlaceholder(json.optString("message"))
      },
      attachmentKind = json.optString("attachmentKind"),
      systemProgress = json.optBoolean("systemProgress", false),
      outgoing = json.optBoolean("outgoing", false),
      seenAt = json.optLong("seenAt"),
      summaryCopy = json.optBoolean("summaryCopy", false),
    )
  }
}

internal object OtherSideNotificationStore {
  private const val PREFS_NAME = "otherside_notification_capture"
  private const val RECORDS_KEY = "records"
  private const val MIGRATION_UNREAD_SUFFIX_KEY = "migration_unread_suffix_v1"
  private val lock = Any()

  private class Snapshot(val raw: String, val records: List<CapturedNotification>)

  /**
   * Última leitura já tratada, válida enquanto o texto gravado for o mesmo. Reler, normalizar e
   * comparar o histórico inteiro a cada consulta prendia a trava e a tela na abertura do app.
   */
  @Volatile
  private var snapshot: Snapshot? = null

  fun save(context: Context, notification: CapturedNotification): Boolean {
    val before = readJson(context).toString()
    val changed = saveIncoming(context, listOf(IncomingCapture(notification, matchDeletionByTime = false)))
    val after = readJson(context).toString()
    return changed.isNotEmpty() || before != after
  }

  /** Guarda várias mensagens da mesma notificação. Devolve só o que mudou. */
  fun saveIncoming(context: Context, incoming: List<IncomingCapture>): List<CapturedNotification> = synchronized(lock) {
    if (incoming.isEmpty()) return emptyList()
    val original = readJson(context)
    val incorporated = CapturedMessageLog.incorporate(maintainStored(context, original), incoming)
    val capped = NotificationAccountCap.capWithEviction(
      newestFirst(deduplicate(context, incorporated.records)),
    )
    if (capped.evicted.isNotEmpty()) {
      MessageOverflowStore.append(context, capped.evicted)
      OtherSideNotificationCaptureModule.getInstance()?.emitMessageOverflow()
    }
    val next = capped.kept
    if (next.toString() != original.toString() || capped.evicted.isNotEmpty()) writeJson(context, next)
    val keptIds = HashSet<String>()
    for (index in 0 until next.length()) {
      next.optJSONObject(index)?.optString("id")?.takeIf { it.isNotEmpty() }?.let(keptIds::add)
    }
    incorporated.changed.filter { it.id in keptIds }
  }

  fun getAll(context: Context): List<CapturedNotification> =
    cached(context) ?: synchronized(lock) { cached(context) ?: load(context) }

  private fun cached(context: Context): List<CapturedNotification>? =
    snapshot?.takeIf { it.raw == readRaw(context) }?.records

  private fun load(context: Context): List<CapturedNotification> {
    val original = readJson(context)
    val records = newestFirst(deduplicate(context, maintainStored(context, original)))
    if (records.length() != original.length() ||
      records.toString() != original.toString()
    ) {
      writeJson(context, records)
    }
    val items = buildList {
      for (index in 0 until records.length()) {
        records.optJSONObject(index)?.let { add(CapturedNotification.fromJson(it)) }
      }
    }
    snapshot = Snapshot(readRaw(context), items)
    return items
  }

  /** Mais novo primeiro, pelo horário do aviso. A ordem em que entrou na lista não conta. */
  internal fun newestFirst(records: JSONArray): JSONArray {
    val items = ArrayList<JSONObject>(records.length())
    for (index in 0 until records.length()) {
      records.optJSONObject(index)?.let(items::add)
    }
    items.sortWith(compareByDescending { it.optLong("receivedAt") })
    return JSONArray().apply { items.forEach(::put) }
  }

  fun delete(context: Context, id: String) = synchronized(lock) {
    val records = readJson(context)
    val updated = JSONArray()
    for (index in 0 until records.length()) {
      val record = records.optJSONObject(index) ?: continue
      if (record.optString("id") != id) updated.put(record)
    }
    writeJson(context, updated)
  }

  fun clear(context: Context) = synchronized(lock) {
    writeJson(context, JSONArray())
  }

  /**
   * Atualiza o motivo do vídeo que o aviso não trouxe.
   * Não troca um arquivo já copiado, nem o aviso que o Android não deixou ler.
   */
  fun updateAudioStatus(context: Context, id: String, status: String): CapturedNotification? = synchronized(lock) {
    val records = readJson(context)
    var changed: CapturedNotification? = null
    for (index in 0 until records.length()) {
      val record = records.optJSONObject(index) ?: continue
      if (record.optString("id") != id) continue
      if (!NoticeVideoMatch.replaceStatus(record.optString("audioStatus"), status)) return null
      record.put("audioStatus", status)
      changed = CapturedNotification.fromJson(record)
      break
    }
    if (changed != null) writeJson(context, records)
    changed
  }

  /**
   * Incorpora o mensagens.json do Drive. JSON inválido não grava nada.
   * Devolve "restored", "unchanged" ou "failed".
   */
  fun restore(context: Context, raw: String): String = synchronized(lock) {
    val current = readJson(context)
    val (outcome, next) = MessageHistoryMerge.restoreInto(current, raw)
    if (outcome == MessageHistoryMerge.RESTORED) writeJson(context, next)
    outcome
  }

  private fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(
    PREFS_NAME,
    Context.MODE_PRIVATE,
  )

  private fun readRaw(context: Context): String =
    preferences(context).getString(RECORDS_KEY, "[]") ?: "[]"

  private fun readJson(context: Context): JSONArray {
    return try {
      JSONArray(readRaw(context))
    } catch (_: Exception) {
      JSONArray()
    }
  }

  /**
   * Título estável + merge pontual do histórico que só mudou "(N mensagens)".
   */
  private fun maintainStored(context: Context, records: JSONArray): JSONArray {
    val prefs = preferences(context)
    if (prefs.getBoolean(MIGRATION_UNREAD_SUFFIX_KEY, false)) {
      return normalizeConversationsJson(records)
    }
    val merged = mergeDuplicateUnreadSuffix(context, records)
    prefs.edit().putBoolean(MIGRATION_UNREAD_SUFFIX_KEY, true).apply()
    return normalizeConversationsJson(merged)
  }

  private fun normalizeConversationsJson(records: JSONArray): JSONArray = JSONArray().apply {
    for (index in 0 until records.length()) {
      val record = records.optJSONObject(index) ?: continue
      val copy = JSONObject(record.toString())
      copy.put(
        "conversation",
        NotificationContent.stableConversationTitle(copy.optString("conversation")),
      )
      put(copy)
    }
  }

  private fun mergeDuplicateUnreadSuffix(context: Context, records: JSONArray): JSONArray {
    val items = ArrayList<CapturedNotification>(records.length())
    for (index in 0 until records.length()) {
      records.optJSONObject(index)?.let {
        items.add(GroupUnreadConversation.normalize(CapturedNotification.fromJson(it)))
      }
    }
    return JSONArray().apply {
      collapseUnreadSuffixOnly(context, items).forEach { put(it.toJson()) }
    }
  }

  /** Remove repetidas; funde só títulos com "(N mensagens)" diferentes. */
  private fun deduplicate(context: Context, records: JSONArray): JSONArray {
    val items = ArrayList<CapturedNotification>(records.length())
    for (index in 0 until records.length()) {
      records.optJSONObject(index)?.let {
        items.add(GroupUnreadConversation.normalize(CapturedNotification.fromJson(it)))
      }
    }
    val originals = SummaryCopy.collapse(items) { from, to ->
      PreservedAudioStore.remapMessageId(context, from, to)
    }
    val collapsed = collapseUnreadSuffixOnly(context, originals)
    val seen = HashSet<String>()
    return JSONArray().apply {
      for (notice in collapsed) {
        val key = GroupUnreadConversation.dedupKey(notice)
        if (seen.add(key)) put(notice.toJson())
      }
    }
  }

  private fun collapseUnreadSuffixOnly(
    context: Context,
    notices: List<CapturedNotification>,
  ): List<CapturedNotification> {
    val out = ArrayList<CapturedNotification>(notices.size)
    for (notice in notices) {
      val mergeIndex = out.indexOfFirst { existing ->
        GroupUnreadConversation.shouldMergeUnreadSuffixDuplicate(existing, notice)
      }
      if (mergeIndex < 0) {
        out.add(notice)
        continue
      }
      val combined = GroupUnreadConversation.mergePair(out[mergeIndex], notice)
      if (combined.id != notice.id) {
        PreservedAudioStore.remapMessageId(context, notice.id, combined.id)
      }
      out[mergeIndex] = combined
    }
    return out
  }

  private fun writeJson(context: Context, records: JSONArray) {
    preferences(context).edit().putString(RECORDS_KEY, records.toString()).apply()
  }
}
