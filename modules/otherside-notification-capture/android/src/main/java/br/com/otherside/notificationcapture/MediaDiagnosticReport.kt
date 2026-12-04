package br.com.otherside.notificationcapture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Relatório texto-plano gravado em arquivo no cache — nunca devolvido inteiro pelo bridge JS
 * (Share EXTRA_TEXT / serialização truncava ~4 KB no meio do listing de Images).
 * Cada seção captura exceções e segue; o fim traz "== FIM ==" + contagem verificável.
 */
internal object MediaDiagnosticReport {
  private const val NEWEST_FILES = 15
  private const val NOTICE_LIMIT = 30
  /** Sempre listar os últimos N cartões de foto/documento mesmo com flood de texto/áudio. */
  private const val MEDIA_NOTICE_LIMIT = 10
  private const val MEDIASTORE_ROWS = 20
  private const val DIR_NAME = "diagnostics"

  private val CLOCK = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).apply {
    timeZone = TimeZone.getDefault()
  }
  private val FILE_STAMP = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
    timeZone = TimeZone.getDefault()
  }

  data class Result(
    val path: String,
    val bytes: Long,
    val sections: Int,
    val complete: Boolean,
    val errors: Int,
  ) {
    fun toMap(): Map<String, Any> = mapOf(
      "path" to path,
      "uri" to "file://$path",
      "bytes" to bytes,
      "sections" to sections,
      "complete" to complete,
      "errors" to errors,
    )
  }

  data class DiagnosticDocHit(
    val name: String,
    val moment: Long,
    val sameAccount: Boolean,
    val rejectReason: String,
  )

  fun buildToFile(context: Context, appVersion: String, versionCode: Int): Result {
    val now = System.currentTimeMillis()
    val dir = File(context.cacheDir, DIR_NAME).apply { mkdirs() }
    val file = File(dir, "otherside-diagnostico-${FILE_STAMP.format(Date(now))}.txt")
    var sections = 0
    var errors = 0
    var sawFim = false

    FileOutputStream(file).use { fos ->
      OutputStreamWriter(fos, StandardCharsets.UTF_8).buffered().use { out ->
        fun line(text: String) {
          out.append(text)
          out.append('\n')
        }

        fun section(title: String, block: () -> Unit) {
          try {
            line("== $title ==")
            block()
            line("section_ok=$title")
          } catch (error: Throwable) {
            errors += 1
            line("section_error=$title ${RecentMediaFiles.formatError(error)}")
          }
          sections += 1
          out.flush()
          runCatching { fos.fd.sync() }
        }

        line("OtherSide Diagnóstico")
        line("gerado=${CLOCK.format(Date(now))}")
        line("appVersion=$appVersion versionCode=$versionCode")
        line("androidSdk=${Build.VERSION.SDK_INT} release=${Build.VERSION.RELEASE}")
        line("device=${Build.MANUFACTURER} ${Build.MODEL}")
        line("reportFile=${file.name}")
        line("")

        section("Permissões") {
          line("notificationListener=${isListenerEnabled(context)}")
          line("manageExternalStorage=${WhatsAppAudioPreserver.isSupported()}")
          if (Build.VERSION.SDK_INT >= 33) {
            line("READ_MEDIA_IMAGES=${granted(context, Manifest.permission.READ_MEDIA_IMAGES)}")
            line("READ_MEDIA_AUDIO=${granted(context, Manifest.permission.READ_MEDIA_AUDIO)}")
            line("READ_MEDIA_VIDEO=${granted(context, Manifest.permission.READ_MEDIA_VIDEO)}")
          } else {
            line("READ_EXTERNAL_STORAGE=${granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)}")
          }
          line("galleryAccess=${GalleryBackup.hasAccess(context)}")
          line("videoAccess=${WhatsAppAudioPreserver.videoAccess(context)}")
          line("videoCaptureEnabled=${WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED}")
        }
        // Local `line` não é referência chamável: passa lambda explícita.
        val emit: (String) -> Unit = { text -> line(text) }
        line("")
        section("Pastas candidatas") { appendRoots(emit, now) }
        line("")
        section("MediaStore recente (WhatsApp / Business)") { appendMediaStore(emit, context, now) }
        line("")
        section("Últimos avisos (~$NOTICE_LIMIT)") {
          line(
            "localCount=${OtherSideNotificationStore.getAll(context).size} " +
              "overflowPendingDrive=${MessageOverflowStore.count(context)}",
          )
          appendNotices(emit, context, now)
        }
        line("")
        section("Últimos documentos (~$MEDIA_NOTICE_LIMIT)") {
          appendMediaKindNotices(emit, context, now, PreservedAudio.KIND_DOCUMENT)
        }
        line("")
        section("Últimas fotos (~$MEDIA_NOTICE_LIMIT)") {
          appendMediaKindNotices(emit, context, now, PreservedAudio.KIND_IMAGE)
        }
        line("")
        section("FileObserver / recuperação") {
          line(WhatsAppAudioPreserver.diagnosticState(context))
        }
        line("")
        section("Índice preservado") { appendPreservedIndex(emit, context) }

        line("== FIM ==")
        line("sections=$sections")
        line("errors=$errors")
        sawFim = true
        out.flush()
        runCatching { fos.fd.sync() }
      }
    }

    file.appendText("finalBytes=${file.length()}\n", StandardCharsets.UTF_8)
    return Result(
      path = file.absolutePath,
      bytes = file.length(),
      sections = sections,
      complete = sawFim && errors == 0,
      errors = errors,
    )
  }

  private fun appendRoots(line: (String) -> Unit, now: Long) {
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory()
    if (base == null) {
      line("externalStorage=null")
      return
    }
    line("externalStorage=${base.absolutePath} canRead=${base.canRead()}")
    for (relative in WhatsAppAudioPreserver.diagnosticRelativeRoots()) {
      try {
        val dir = File(base, relative)
        val exists = dir.isDirectory
        line("root=$relative exists=$exists canRead=${if (exists) dir.canRead() else false}")
        if (!exists || !dir.canRead()) continue
        val newest = RecentMediaFiles.newest(
          root = dir,
          limit = NEWEST_FILES,
          maxVisit = RecentMediaFiles.DEFAULT_MAX_VISIT,
        ) { it.isFile && it.length() > 0L }
        if (newest.truncated) {
          line("  walk_truncated=true visited=${newest.visited} maxVisit=${RecentMediaFiles.DEFAULT_MAX_VISIT}")
        }
        if (newest.error != null) {
          line("  walk_error=${newest.error}")
        }
        for (file in newest.files) {
          try {
            val stamps = WhatsAppAudioPreserver.diagnosticFileStamps(file)
            val rel = file.absolutePath.removePrefix(base.absolutePath).trimStart('/')
            line(
              "  file=$rel size=${file.length()} mtime=${fmt(file.lastModified())} " +
                "stamps=${stamps.joinToString(",") { fmt(it) }} " +
                "inWindow=${WhatsAppAudioPreserver.includeInRecoveryScan(file, now)}",
            )
          } catch (error: Throwable) {
            line("  file_error=${file.name} ${RecentMediaFiles.formatError(error)}")
          }
        }
      } catch (error: Throwable) {
        line("root_error=$relative ${RecentMediaFiles.formatError(error)}")
      }
    }
  }

  private fun appendMediaStore(line: (String) -> Unit, context: Context, now: Long) {
    val cutoffSec = (now - 14L * 24 * 60 * 60 * 1000) / 1000L
    listOf(
      "Images" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
      },
      "Files" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Files.getContentUri("external")
      },
    ).forEach { (label, collection) ->
      try {
        line("collection=$label")
        appendMediaStoreRows(line, context, collection, cutoffSec)
      } catch (error: Throwable) {
        line("collection_error=$label ${RecentMediaFiles.formatError(error)}")
      }
    }
  }

  private fun appendMediaStoreRows(
    line: (String) -> Unit,
    context: Context,
    collection: android.net.Uri,
    cutoffSec: Long,
  ) {
    val projection = mutableListOf(
      MediaStore.MediaColumns._ID,
      MediaStore.MediaColumns.DISPLAY_NAME,
      MediaStore.MediaColumns.SIZE,
      MediaStore.MediaColumns.DATE_MODIFIED,
      MediaStore.MediaColumns.DATE_ADDED,
      MediaStore.MediaColumns.DATA,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      projection.add(MediaStore.MediaColumns.RELATIVE_PATH)
    }
    val selection =
      "(${MediaStore.MediaColumns.DATE_ADDED} >= ? OR ${MediaStore.MediaColumns.DATE_MODIFIED} >= ?)"
    val cursor = runCatching {
      context.contentResolver.query(
        collection,
        projection.toTypedArray(),
        selection,
        arrayOf(cutoffSec.toString(), cutoffSec.toString()),
        "${MediaStore.MediaColumns.DATE_ADDED} DESC",
      )
    }.getOrNull()
    if (cursor == null) {
      line("  query=failed")
      return
    }
    var shown = 0
    cursor.use { rows ->
      val nameCol = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
      val sizeCol = rows.getColumnIndex(MediaStore.MediaColumns.SIZE)
      val modifiedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
      val addedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
      val dataCol = rows.getColumnIndex(MediaStore.MediaColumns.DATA)
      val relativeCol = rows.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
      if (nameCol < 0) {
        line("  query=no_name_column")
        return@use
      }
      while (rows.moveToNext() && shown < MEDIASTORE_ROWS) {
        val name = rows.getString(nameCol)?.trim().orEmpty()
        val relative = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
        val data = if (dataCol >= 0) rows.getString(dataCol).orEmpty() else ""
        val path = data.ifBlank { relative }
        val lower = path.lowercase(Locale.ROOT)
        if (!lower.contains("whatsapp") && !lower.contains("download")) continue
        val size = if (sizeCol >= 0) rows.getLong(sizeCol) else 0L
        val modifiedAt = if (modifiedCol >= 0) rows.getLong(modifiedCol) * 1000L else 0L
        val addedAt = if (addedCol >= 0) rows.getLong(addedCol) * 1000L else 0L
        line(
          "  name=$name size=$size added=${fmt(addedAt)} modified=${fmt(modifiedAt)} " +
            "path=${path.take(180)} dataBlank=${data.isBlank()}",
        )
        shown += 1
      }
    }
    if (shown == 0) line("  (nenhuma linha WhatsApp/Download recente)")
  }

  private fun appendNotices(line: (String) -> Unit, context: Context, now: Long) {
    val notices = OtherSideNotificationStore.getAll(context)
      .sortedByDescending { it.receivedAt }
      .take(NOTICE_LIMIT)
    val preserved = PreservedAudioStore.getAll(context)
    val byMessageId = preserved
      .filter { it.messageId.isNotBlank() }
      .groupBy { it.messageId }
    for (notice in notices) {
      try {
        val kind = when {
          notice.attachmentKind.isNotBlank() -> notice.attachmentKind
          NotificationVideo.isDocumentNotice(notice.message) -> PreservedAudio.KIND_DOCUMENT
          NotificationVideo.isImageNotice(notice.message) -> PreservedAudio.KIND_IMAGE
          AudioAttachmentDiagnostics.mentionsAudio(notice.message) -> PreservedAudio.KIND_AUDIO
          NotificationVideo.isVideoNotice(notice.message) -> PreservedAudio.KIND_VIDEO
          else -> "text"
        }
        val fileName = NoticeDocumentMatch.fileNameFromMessage(notice.message).orEmpty()
        val label = mediaLabel(notice.message, fileName)
        val linked = byMessageId[notice.id].orEmpty()
        val timeLinked = if (linked.isEmpty() && kind != "text") {
          closestPreserved(preserved, notice, kind)
        } else {
          null
        }
        val seekNote = when (kind) {
          PreservedAudio.KIND_DOCUMENT -> documentSeekNote(context, notice, fileName, now)
          PreservedAudio.KIND_IMAGE -> imageSeekNote(notice, preserved, now)
          else -> ""
        }
        line(
          "id=${notice.id.take(12)} at=${fmt(notice.receivedAt)} pkg=${notice.packageName} " +
            "kind=$kind status=${notice.audioStatus} label=$label " +
            "fileName=${fileName.ifBlank { "-" }} " +
            "linked=${linked.joinToString("|") { "${it.kind}:${it.fileName}" }.ifBlank { "-" }} " +
            "timeCandidate=${timeLinked ?: "-"}" +
            if (seekNote.isNotEmpty()) " seek=$seekNote" else "",
        )
      } catch (error: Throwable) {
        line("notice_error=${notice.id.take(12)} ${RecentMediaFiles.formatError(error)}")
      }
    }
  }

  private fun appendMediaKindNotices(
    line: (String) -> Unit,
    context: Context,
    now: Long,
    kind: String,
  ) {
    val preserved = PreservedAudioStore.getAll(context)
    val byMessageId = preserved
      .filter { it.messageId.isNotBlank() }
      .groupBy { it.messageId }
    val notices = OtherSideNotificationStore.getAll(context)
      .filter { record ->
        when (kind) {
          PreservedAudio.KIND_DOCUMENT ->
            record.attachmentKind == PreservedAudio.KIND_DOCUMENT ||
              NotificationVideo.isDocumentNotice(record.message)
          PreservedAudio.KIND_IMAGE ->
            record.attachmentKind == PreservedAudio.KIND_IMAGE ||
              NotificationVideo.isImageNotice(record.message)
          else -> false
        }
      }
      .sortedByDescending { it.receivedAt }
      .take(MEDIA_NOTICE_LIMIT)
    line("count=${notices.size} kind=$kind")
    if (notices.isEmpty()) {
      line("  (nenhum cartão deste tipo)")
      return
    }
    for (notice in notices) {
      val fileName = NoticeDocumentMatch.fileNameFromMessage(notice.message).orEmpty()
      val label = mediaLabel(notice.message, fileName)
      val linked = byMessageId[notice.id].orEmpty()
      val seekNote = when (kind) {
        PreservedAudio.KIND_DOCUMENT -> documentSeekNote(context, notice, fileName, now)
        PreservedAudio.KIND_IMAGE -> imageSeekNote(notice, preserved, now)
        else -> ""
      }
      line(
        "id=${notice.id.take(12)} at=${fmt(notice.receivedAt)} pkg=${notice.packageName} " +
          "status=${notice.audioStatus} label=$label " +
          "fileName=${fileName.ifBlank { "-" }} " +
          "linked=${linked.joinToString("|") { "${it.kind}:${it.fileName}" }.ifBlank { "-" }}" +
          if (seekNote.isNotEmpty()) " seek=$seekNote" else "",
      )
    }
  }

  private fun documentSeekNote(
    context: Context,
    notice: CapturedNotification,
    fileName: String,
    now: Long,
  ): String {
    if (fileName.isEmpty()) return "no_filename"
    if (notice.audioStatus == AudioAttachmentDiagnostics.SAVED) return "saved"
    val hits = WhatsAppAudioPreserver.diagnosticDocumentHits(context, notice, fileName)
    if (hits.isEmpty()) {
      return "no_hits;foldersReadable=${WhatsAppAudioPreserver.diagnosticDocumentFoldersReadable()};" +
        "canSearch=${WhatsAppAudioPreserver.isSupported() || WhatsAppAudioPreserver.diagnosticCanReadDocuments(context)};" +
        "ageMs=${now - notice.receivedAt}"
    }
    // Mesma decideHit do pipeline — reason=ok implica accepts=true.
    return hits.take(5).joinToString(";") { hit ->
      "name=${hit.name} moment=${fmt(hit.moment)} sameAccount=${hit.sameAccount} " +
        "accepts=${hit.rejectReason == "ok" || hit.rejectReason == "ok_stem"} reason=${hit.rejectReason}"
    }
  }

  private fun imageSeekNote(
    notice: CapturedNotification,
    preserved: List<PreservedAudio>,
    now: Long,
  ): String {
    if (notice.audioStatus == AudioAttachmentDiagnostics.SAVED) return "saved"
    val near = preserved
      .filter { it.kind == PreservedAudio.KIND_IMAGE }
      .filter {
        WhatsAppAudioPreserver.accountsCompatible(
          notice.packageName,
          path = PartialCopyDedup.sourcePathOf(it.sourceKey).orEmpty(),
          filePackage = it.sourcePackage,
        )
      }
      .map { media ->
        val moment = maxOf(media.originalModifiedAt, media.preservedAt)
        val sameAccount = WhatsAppAudioPreserver.accountsCompatible(
          notice.packageName,
          path = PartialCopyDedup.sourcePathOf(media.sourceKey).orEmpty(),
          filePackage = media.sourcePackage,
        )
        val decision = NoticeImageMatch.decideHit(
          hitMoment = moment,
          noticeReceivedAt = notice.receivedAt,
          sameAccount = sameAccount,
        )
        val originOk = WhatsAppAudioPreserver.imageOriginAllowedForNotice(
          media.origin,
          moment,
          notice.receivedAt,
        )
        val accepts = decision.accepts && originOk
        val reason = when {
          accepts -> decision.reason
          !sameAccount -> "account_mismatch"
          !originOk -> "origin_sent"
          else -> decision.reason
        }
        Triple(media, moment, accepts to reason)
      }
      .sortedBy { kotlin.math.abs(it.second - notice.receivedAt) }
      .take(5)
    if (near.isEmpty()) return "no_preserved_images;ageMs=${now - notice.receivedAt}"
    return near.joinToString(";") { (media, moment, result) ->
      val (accepts, reason) = result
      "name=${media.fileName} moment=${fmt(moment)} origin=${media.origin} " +
        "messageId=${media.messageId.ifBlank { "-" }} accepts=$accepts reason=$reason " +
        "deltaMs=${moment - notice.receivedAt}"
    }
  }

  private fun closestPreserved(
    preserved: List<PreservedAudio>,
    notice: CapturedNotification,
    kind: String,
  ): String {
    val account = NoticeDocumentMatch.accountOf(notice.packageName)
    return preserved
      .filter { it.kind == kind }
      .filter { NoticeDocumentMatch.accountOf(it.sourcePackage) == account }
      .minByOrNull { media ->
        kotlin.math.abs(maxOf(media.originalModifiedAt, media.preservedAt) - notice.receivedAt)
      }
      ?.let { media ->
        val moment = maxOf(media.originalModifiedAt, media.preservedAt)
        "${media.fileName}@${fmt(moment)}(delta=${moment - notice.receivedAt})"
      }
      .orEmpty()
  }

  private fun appendPreservedIndex(line: (String) -> Unit, context: Context) {
    val all = PreservedAudioStore.getAll(context)
    val byKind = all.groupingBy { it.kind }.eachCount()
    line(
      "counts=" + PreservedMediaCap.DEFAULT_LIMITS.keys.joinToString(" ") { kind ->
        "$kind=${byKind[kind] ?: 0}/${PreservedMediaCap.DEFAULT_LIMITS[kind]}"
      },
    )
    val docs = all.filter { it.kind == PreservedAudio.KIND_DOCUMENT }
      .sortedByDescending { maxOf(it.originalModifiedAt, it.preservedAt) }
      .take(25)
    line("docsNewest=${docs.size}")
    for (doc in docs) {
      line(
        "  doc=${doc.fileName} size=${doc.sizeBytes} pkg=${doc.sourcePackage} " +
          "origin=${doc.origin} mtime=${fmt(doc.originalModifiedAt)} " +
          "preserved=${fmt(doc.preservedAt)} messageId=${doc.messageId.ifBlank { "-" }}",
      )
    }
  }

  private fun mediaLabel(message: String, fileName: String): String {
    // Sem "(1 página)" / LRM — mesmo strip do cartão na UI.
    val body = NoticeDocumentMatch.messageForDedup(message)
      .lineSequence()
      .lastOrNull()
      ?.trim()
      .orEmpty()
      .replace(Regex("\\s+"), " ")
      .take(80)
    if (fileName.isNotEmpty() && body.isNotEmpty()) return body
    return body.ifBlank { fileName.ifBlank { "-" } }
  }

  private fun fmt(epochMs: Long): String =
    if (epochMs <= 0L) "-" else CLOCK.format(Date(epochMs))

  private fun granted(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

  private fun isListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
      context.contentResolver,
      "enabled_notification_listeners",
    ) ?: return false
    return enabled.split(":").any { it.startsWith("${context.packageName}/") }
  }
}
