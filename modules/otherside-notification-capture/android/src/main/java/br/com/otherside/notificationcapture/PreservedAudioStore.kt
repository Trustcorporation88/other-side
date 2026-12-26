package br.com.otherside.notificationcapture

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal data class PreservedAudio(
  val id: String,
  val sourceKey: String,
  val fileName: String,
  val localPath: String,
  val sizeBytes: Long,
  val sourcePackage: String,
  val origin: String,
  val originalModifiedAt: Long,
  val preservedAt: Long,
  val kind: String = KIND_AUDIO,
  val thumbPath: String = "",
  val messageId: String = "",
  /** Horário real do arquivo no disco. Não é reescrito pelo carimbo do aviso. */
  val fileModifiedAt: Long = 0L,
  /** O arquivo veio dentro do próprio aviso: a ligação é certa e nunca é recalculada. */
  val exactLink: Boolean = false,
  /** Ligada pelo número do WhatsApp ([NoticeNumberLinker]). O horário do arquivo é bem depois do da mensagem. */
  val orderLink: Boolean = false,
) {
  fun toMap(): Map<String, Any> = mapOf(
    "id" to id,
    "fileName" to fileName,
    "localPath" to localPath,
    "uri" to "file://$localPath",
    "thumbUri" to if (thumbPath.isNotEmpty()) "file://$thumbPath" else "",
    "sizeBytes" to sizeBytes,
    "sourcePackage" to sourcePackage,
    "sourceKey" to sourceKey,
    "origin" to origin,
    "originalModifiedAt" to originalModifiedAt,
    "preservedAt" to preservedAt,
    "kind" to kind,
    "messageId" to messageId,
    "fileModifiedAt" to fileModifiedAt,
    "exactLink" to exactLink,
    "orderLink" to orderLink,
  )

  fun toJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("sourceKey", sourceKey)
    put("fileName", fileName)
    put("localPath", localPath)
    put("sizeBytes", sizeBytes)
    put("sourcePackage", sourcePackage)
    put("origin", origin)
    put("originalModifiedAt", originalModifiedAt)
    put("preservedAt", preservedAt)
    put("kind", kind)
    put("thumbPath", thumbPath)
    if (messageId.isNotEmpty()) put("messageId", messageId)
    if (fileModifiedAt > 0L) put("fileModifiedAt", fileModifiedAt)
    if (exactLink) put("exactLink", true)
    if (orderLink) put("orderLink", true)
  }

  companion object {
    const val ORIGIN_RECEIVED = "received"
    const val ORIGIN_SENT = "sent"
    const val ORIGIN_UNKNOWN = "unknown"
    const val KIND_AUDIO = "audio"
    const val KIND_IMAGE = "image"
    const val KIND_DOCUMENT = "document"
    const val KIND_VIDEO = "video"

    fun fromJson(json: JSONObject): PreservedAudio = PreservedAudio(
      id = json.optString("id"),
      sourceKey = json.optString("sourceKey"),
      fileName = json.optString("fileName"),
      localPath = json.optString("localPath"),
      sizeBytes = json.optLong("sizeBytes"),
      sourcePackage = json.optString("sourcePackage"),
      origin = json.optString("origin", ORIGIN_UNKNOWN),
      originalModifiedAt = json.optLong("originalModifiedAt"),
      preservedAt = json.optLong("preservedAt"),
      kind = json.optString("kind", KIND_AUDIO),
      thumbPath = json.optString("thumbPath", ""),
      messageId = json.optString("messageId", ""),
      fileModifiedAt = json.optLong("fileModifiedAt"),
      exactLink = json.optBoolean("exactLink", false),
      orderLink = json.optBoolean("orderLink", false),
    )
  }
}

/**
 * Índice local da mídia já copiada. O arquivo fica no armazenamento privado do app.
 * O índice é lido uma vez e mantido em memória: reler e regravar o JSON inteiro a cada
 * arquivo da varredura travava o app.
 */
internal object PreservedAudioStore {
  private const val PREFS_NAME = "otherside_preserved_audio"
  private const val RECORDS_KEY = "records"
  private val lock = Any()

  private var records: JSONArray? = null
  /**
   * Cópia pronta para leitura. A tela lê daqui sem esperar a trava, que fica ocupada
   * enquanto o índice é gravado em disco.
   */
  @Volatile
  private var snapshot: List<PreservedAudio>? = null
  private val fileKeys = HashSet<String>()
  private val sourceKeys = HashSet<String>()
  private val scopedNameSizeKeys = HashSet<String>()

  /** Mesmo arquivo de origem, mesmo que a chave antiga ainda traga a data de modificação. */
  fun hasSameFile(context: Context, path: String, size: Long): Boolean = synchronized(lock) {
    loaded(context)
    path.isNotEmpty() && size > 0L && fileKeys.contains("$path|$size")
  }

  /**
   * Mesmo nome e tamanho dentro da mesma conta e origem (enviado vs recebido).
   * Evita que enviar de uma conta (Business) para a outra (Pessoal) bloqueie a cópia recebida.
   */
  fun hasSameNameAndSize(
    context: Context,
    fileName: String,
    size: Long,
    sourcePackage: String,
    origin: String,
  ): Boolean = synchronized(lock) {
    if (fileName.isEmpty() || size <= 0L) return false
    loaded(context)
    scopedNameSizeKeys.contains(scopedNameSizeKey(sourcePackage, origin, fileName, size))
  }

  fun findByNameAndSize(
    context: Context,
    fileName: String,
    size: Long,
    sourcePackage: String,
    origin: String,
  ): PreservedAudio? = synchronized(lock) {
    if (fileName.isEmpty() || size <= 0L) return null
    val current = loaded(context)
    for (index in 0 until current.length()) {
      val record = current.optJSONObject(index) ?: continue
      if (
        record.optString("fileName") == fileName &&
        record.optLong("sizeBytes") == size &&
        record.optString("sourcePackage") == sourcePackage &&
        record.optString("origin", PreservedAudio.ORIGIN_UNKNOWN) == origin
      ) {
        return PreservedAudio.fromJson(record)
      }
    }
    null
  }

  fun update(context: Context, audio: PreservedAudio): PreservedAudio? = synchronized(lock) {
    val current = loaded(context)
    val all = ArrayList<JSONObject>(current.length())
    var replaced = false
    for (index in 0 until current.length()) {
      val record = current.optJSONObject(index) ?: continue
      if (record.optString("id") == audio.id) {
        all.add(audio.toJson())
        replaced = true
      } else {
        all.add(record)
      }
    }
    if (!replaced) return null
    all.sortByDescending(::momentOf)
    store(context, JSONArray(all))
    audio
  }

  /**
   * Troca a mensagem de várias fotos numa gravação só e devolve as que mudaram.
   * Uma foto que acabou de ganhar ligação certa pelo aviso não é mexida.
   * [byNumber] são as ligadas pelo número do WhatsApp.
   */
  fun relink(
    context: Context,
    links: Map<String, String>,
    byNumber: Set<String> = emptySet(),
  ): List<PreservedAudio> = synchronized(lock) {
    val current = loaded(context)
    val changed = ArrayList<PreservedAudio>()
    for (index in 0 until current.length()) {
      val record = current.optJSONObject(index) ?: continue
      val next = links[record.optString("id")] ?: continue
      if (record.optString("messageId") == next || record.optBoolean("exactLink", false)) continue
      // O horário real fica guardado antes de perder a referência do vínculo antigo.
      if (record.optLong("fileModifiedAt") <= 0L) {
        val fileAt = WhatsAppAudioPreserver.realImageFileTime(PreservedAudio.fromJson(record))
        if (fileAt > 0L) record.put("fileModifiedAt", fileAt)
      }
      record.put("messageId", next)
      if (record.optString("id") in byNumber) record.put("orderLink", true) else record.remove("orderLink")
      changed.add(PreservedAudio.fromJson(record))
    }
    if (changed.isNotEmpty()) store(context, current)
    changed
  }

  /**
   * Com o índice cheio, um arquivo mais antigo que todos os guardados seria copiado e descartado
   * em seguida, de novo a cada varredura, atrasando a foto que acabou de chegar.
   */
  fun hasRoomFor(context: Context, kind: String, moment: Long): Boolean {
    val limit = PreservedMediaCap.DEFAULT_LIMITS[kind] ?: return true
    val sameKind = getAll(context).filter { it.kind == kind }
    if (sameKind.size < limit) return true
    return moment > sameKind.minOf { if (it.originalModifiedAt > 0L) it.originalModifiedAt else it.preservedAt }
  }

  internal fun resetForTests(context: Context) {
    synchronized(lock) {
      records = null
      snapshot = null
      fileKeys.clear()
      sourceKeys.clear()
      scopedNameSizeKeys.clear()
      preferences(context).edit().clear().commit()
    }
  }

  fun save(context: Context, audio: PreservedAudio): Boolean =
    saveAll(context, listOf(audio)).isNotEmpty()

  /** Grava um lote de uma vez e devolve só os itens que entraram no índice. */
  fun saveAll(context: Context, items: List<PreservedAudio>): List<PreservedAudio> = synchronized(lock) {
    val current = loaded(context)
    val fresh = items.filter { !sourceKeys.contains(it.sourceKey) }.distinctBy { it.sourceKey }
    if (fresh.isEmpty()) return emptyList()

    val all = ArrayList<JSONObject>(current.length() + fresh.size)
    fresh.forEach { all.add(it.toJson()) }
    for (index in 0 until current.length()) current.optJSONObject(index)?.let(all::add)
    all.sortByDescending(::momentOf)

    val deduped = PartialCopyDedup.dedupe(JSONArray(all))
    val capped = PreservedMediaCap.cap(deduped.kept)
    store(context, capped.kept)
    (deduped.dropped + capped.dropped).forEach(::deleteFiles)

    val keptIds = HashSet<String>()
    for (index in 0 until capped.kept.length()) {
      capped.kept.optJSONObject(index)?.optString("id")?.let(keptIds::add)
    }
    fresh.filter { keptIds.contains(it.id) }
  }

  fun getAll(context: Context): List<PreservedAudio> {
    snapshot?.let { return it }
    return synchronized(lock) {
      loaded(context)
      snapshot.orEmpty()
    }
  }

  fun find(context: Context, id: String): PreservedAudio? =
    getAll(context).firstOrNull { it.id == id }

  /** Arquivo original na pasta do WhatsApp, se ainda existir inteiro. */
  fun originalFile(context: Context, id: String): File? {
    val record = find(context, id) ?: return null
    val path = PartialCopyDedup.sourcePathOf(record.sourceKey) ?: return null
    val original = File(path)
    return if (original.isFile && original.length() >= record.sizeBytes && original.length() > 0L) original else null
  }

  /** Mantém a ligação da mídia quando dois ids de mensagem viram um só. */
  fun remapMessageId(context: Context, fromId: String, toId: String) {
    if (fromId.isBlank() || toId.isBlank() || fromId == toId) return
    synchronized(lock) {
      val current = loaded(context)
      var touched = false
      for (index in 0 until current.length()) {
        val record = current.optJSONObject(index) ?: continue
        if (record.optString("messageId") != fromId) continue
        record.put("messageId", toId)
        touched = true
      }
      if (touched) store(context, current)
    }
  }

  fun delete(context: Context, id: String) = synchronized(lock) {
    val current = loaded(context)
    val updated = JSONArray()
    for (index in 0 until current.length()) {
      val record = current.optJSONObject(index) ?: continue
      if (record.optString("id") != id) updated.put(record)
    }
    store(context, updated)
  }

  fun clear(context: Context) = synchronized(lock) {
    store(context, JSONArray())
  }

  /** Chave sem a data de modificação que as versões antigas gravavam no fim. */
  internal fun fileKeyOf(sourceKey: String): String {
    val parts = sourceKey.split('|')
    if (parts.size < 3) return sourceKey
    return if (parts.last().all(Char::isDigit) && parts[parts.size - 2].all(Char::isDigit)) {
      parts.dropLast(1).joinToString("|")
    } else {
      sourceKey
    }
  }

  private fun momentOf(record: JSONObject): Long =
    record.optLong("originalModifiedAt").takeIf { it > 0L } ?: record.optLong("preservedAt")

  private fun deleteFiles(record: JSONObject) {
    listOf(record.optString("localPath"), record.optString("thumbPath"))
      .filter { it.isNotEmpty() }
      .forEach { path -> runCatching { File(path).delete() } }
  }

  private fun loaded(context: Context): JSONArray {
    records?.let { return it }
    val raw = preferences(context).getString(RECORDS_KEY, "[]") ?: "[]"
    val parsed = try {
      JSONArray(raw)
    } catch (_: Exception) {
      JSONArray()
    }
    // Repara índices antigos que guardaram a cópia cortada ao lado da inteira.
    val deduped = PartialCopyDedup.dedupe(parsed)
    if (deduped.dropped.isNotEmpty()) {
      store(context, deduped.kept)
      deduped.dropped.forEach(::deleteFiles)
      return deduped.kept
    }
    remember(parsed)
    return parsed
  }

  private fun store(context: Context, updated: JSONArray) {
    remember(updated)
    preferences(context).edit().putString(RECORDS_KEY, updated.toString()).commit()
  }

  private fun remember(updated: JSONArray) {
    records = updated
    fileKeys.clear()
    sourceKeys.clear()
    scopedNameSizeKeys.clear()
    val items = ArrayList<PreservedAudio>(updated.length())
    for (index in 0 until updated.length()) {
      val record = updated.optJSONObject(index) ?: continue
      items.add(PreservedAudio.fromJson(record))
      val key = record.optString("sourceKey").orEmpty()
      if (key.isNotEmpty()) {
        sourceKeys.add(key)
        fileKeys.add(fileKeyOf(key))
      }
      val fileName = record.optString("fileName").orEmpty()
      val sizeBytes = record.optLong("sizeBytes")
      if (fileName.isNotEmpty() && sizeBytes > 0L) {
        scopedNameSizeKeys.add(
          scopedNameSizeKey(
            record.optString("sourcePackage"),
            record.optString("origin", PreservedAudio.ORIGIN_UNKNOWN),
            fileName,
            sizeBytes,
          ),
        )
      }
    }
    snapshot = items
  }

  private fun scopedNameSizeKey(
    sourcePackage: String,
    origin: String,
    fileName: String,
    size: Long,
  ): String = "$sourcePackage|$origin|$fileName|$size"

  private fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(
    PREFS_NAME,
    Context.MODE_PRIVATE,
  )
}
