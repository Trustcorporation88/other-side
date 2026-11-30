package br.com.otherside.notificationcapture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Relatório texto-plano para o dono enviar (WhatsApp / Drive / e-mail).
 * Sem corpos de mensagem além do rótulo de mídia e do nome do arquivo,
 * sem telefones, sem tokens.
 */
internal object MediaDiagnosticReport {
  private const val NEWEST_FILES = 15
  private const val NOTICE_LIMIT = 30
  private const val MEDIASTORE_ROWS = 20

  private val CLOCK = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).apply {
    timeZone = TimeZone.getDefault()
  }

  fun build(context: Context, appVersion: String, versionCode: Int): String {
    val sb = StringBuilder()
    val now = System.currentTimeMillis()
    sb.appendLine("OtherSide Diagnóstico")
    sb.appendLine("gerado=${CLOCK.format(Date(now))}")
    sb.appendLine("appVersion=$appVersion versionCode=$versionCode")
    sb.appendLine("androidSdk=${Build.VERSION.SDK_INT} release=${Build.VERSION.RELEASE}")
    sb.appendLine("device=${Build.MANUFACTURER} ${Build.MODEL}")
    sb.appendLine()

    appendPermissions(sb, context)
    sb.appendLine()
    appendRoots(sb, now)
    sb.appendLine()
    appendMediaStore(sb, context, now)
    sb.appendLine()
    appendNotices(sb, context, now)
    sb.appendLine()
    appendPreserverState(sb, context)
    sb.appendLine()
    appendPreservedIndex(sb, context)
    return sb.toString().trimEnd() + "\n"
  }

  private fun appendPermissions(sb: StringBuilder, context: Context) {
    sb.appendLine("== Permissões ==")
    sb.appendLine("notificationListener=${isListenerEnabled(context)}")
    sb.appendLine("manageExternalStorage=${WhatsAppAudioPreserver.isSupported()}")
    if (Build.VERSION.SDK_INT >= 33) {
      sb.appendLine("READ_MEDIA_IMAGES=${granted(context, Manifest.permission.READ_MEDIA_IMAGES)}")
      sb.appendLine("READ_MEDIA_AUDIO=${granted(context, Manifest.permission.READ_MEDIA_AUDIO)}")
      sb.appendLine("READ_MEDIA_VIDEO=${granted(context, Manifest.permission.READ_MEDIA_VIDEO)}")
    } else {
      sb.appendLine(
        "READ_EXTERNAL_STORAGE=${granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)}",
      )
    }
    sb.appendLine("galleryAccess=${GalleryBackup.hasAccess(context)}")
    sb.appendLine("videoAccess=${WhatsAppAudioPreserver.videoAccess(context)}")
    sb.appendLine("videoCaptureEnabled=${WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED}")
  }

  private fun appendRoots(sb: StringBuilder, now: Long) {
    sb.appendLine("== Pastas candidatas ==")
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory()
    if (base == null) {
      sb.appendLine("externalStorage=null")
      return
    }
    sb.appendLine("externalStorage=${base.absolutePath} canRead=${base.canRead()}")
    for (relative in WhatsAppAudioPreserver.diagnosticRelativeRoots()) {
      val dir = File(base, relative)
      val exists = dir.isDirectory
      sb.appendLine(
        "root=$relative exists=$exists canRead=${if (exists) dir.canRead() else false}",
      )
      if (!exists || !dir.canRead()) continue
      val files = runCatching {
        dir.walkTopDown()
          .filter { it.isFile && it.length() > 0L }
          .sortedByDescending { it.lastModified() }
          .take(NEWEST_FILES)
          .toList()
      }.getOrElse { emptyList() }
      for (file in files) {
        val stamps = WhatsAppAudioPreserver.diagnosticFileStamps(file)
        val rel = file.absolutePath.removePrefix(base.absolutePath).trimStart('/')
        sb.appendLine(
          "  file=$rel size=${file.length()} mtime=${fmt(file.lastModified())} " +
            "stamps=${stamps.joinToString(",") { fmt(it) }} " +
            "inWindow=${WhatsAppAudioPreserver.includeInRecoveryScan(file, now)}",
        )
      }
    }
  }

  private fun appendMediaStore(sb: StringBuilder, context: Context, now: Long) {
    sb.appendLine("== MediaStore recente (WhatsApp / Business) ==")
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
      sb.appendLine("collection=$label")
      appendMediaStoreRows(sb, context, collection, cutoffSec)
    }
  }

  private fun appendMediaStoreRows(
    sb: StringBuilder,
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
      sb.appendLine("  query=failed")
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
        sb.appendLine("  query=no_name_column")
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
        sb.appendLine(
          "  name=$name size=$size added=${fmt(addedAt)} modified=${fmt(modifiedAt)} " +
            "path=${path.take(180)}",
        )
        shown += 1
      }
    }
    if (shown == 0) sb.appendLine("  (nenhuma linha WhatsApp/Download recente)")
  }

  private fun appendNotices(sb: StringBuilder, context: Context, now: Long) {
    sb.appendLine("== Últimos avisos (~$NOTICE_LIMIT) ==")
    val notices = OtherSideNotificationStore.getAll(context)
      .sortedByDescending { it.receivedAt }
      .take(NOTICE_LIMIT)
    val preserved = PreservedAudioStore.getAll(context)
    val byMessageId = preserved
      .filter { it.messageId.isNotBlank() }
      .groupBy { it.messageId }
    for (notice in notices) {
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
      sb.appendLine(
        "id=${notice.id.take(12)} at=${fmt(notice.receivedAt)} pkg=${notice.packageName} " +
          "kind=$kind status=${notice.audioStatus} label=$label " +
          "fileName=${fileName.ifBlank { "-" }} " +
          "linked=${linked.joinToString("|") { "${it.kind}:${it.fileName}" }.ifBlank { "-" }} " +
          "timeCandidate=${timeLinked ?: "-"}" +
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
    return hits.take(5).joinToString(";") { hit ->
      val ok = NoticeDocumentMatch.acceptsHit(
        noticeFileName = fileName,
        hitName = hit.name,
        hitMoment = hit.moment,
        noticeReceivedAt = notice.receivedAt,
        sameAccount = hit.sameAccount,
      )
      "name=${hit.name} moment=${fmt(hit.moment)} sameAccount=${hit.sameAccount} accepts=$ok reason=${hit.rejectReason}"
    }
  }

  private fun imageSeekNote(
    notice: CapturedNotification,
    preserved: List<PreservedAudio>,
    now: Long,
  ): String {
    if (notice.audioStatus == AudioAttachmentDiagnostics.SAVED) return "saved"
    val account = NoticeImageMatch.accountOf(notice.packageName)
    val near = preserved
      .filter { it.kind == PreservedAudio.KIND_IMAGE }
      .filter { NoticeImageMatch.accountOf(it.sourcePackage) == account }
      .map { media ->
        val moment = maxOf(media.originalModifiedAt, media.preservedAt)
        val accepts = NoticeImageMatch.acceptsHit(
          hitMoment = moment,
          noticeReceivedAt = notice.receivedAt,
          sameAccount = true,
        )
        Triple(media, moment, accepts)
      }
      .sortedBy { kotlin.math.abs(it.second - notice.receivedAt) }
      .take(5)
    if (near.isEmpty()) return "no_preserved_images;ageMs=${now - notice.receivedAt}"
    return near.joinToString(";") { (media, moment, accepts) ->
      "name=${media.fileName} moment=${fmt(moment)} origin=${media.origin} " +
        "messageId=${media.messageId.ifBlank { "-" }} accepts=$accepts " +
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

  private fun appendPreserverState(sb: StringBuilder, context: Context) {
    sb.appendLine("== FileObserver / recuperação ==")
    sb.appendLine(WhatsAppAudioPreserver.diagnosticState(context))
  }

  private fun appendPreservedIndex(sb: StringBuilder, context: Context) {
    sb.appendLine("== Índice preservado ==")
    val all = PreservedAudioStore.getAll(context)
    val byKind = all.groupingBy { it.kind }.eachCount()
    sb.appendLine(
      "counts=" + PreservedMediaCap.DEFAULT_LIMITS.keys.joinToString(" ") { kind ->
        "$kind=${byKind[kind] ?: 0}/${PreservedMediaCap.DEFAULT_LIMITS[kind]}"
      },
    )
    val docs = all.filter { it.kind == PreservedAudio.KIND_DOCUMENT }
      .sortedByDescending { maxOf(it.originalModifiedAt, it.preservedAt) }
      .take(25)
    sb.appendLine("docsNewest=${docs.size}")
    for (doc in docs) {
      sb.appendLine(
        "  doc=${doc.fileName} size=${doc.sizeBytes} pkg=${doc.sourcePackage} " +
          "origin=${doc.origin} mtime=${fmt(doc.originalModifiedAt)} " +
          "preserved=${fmt(doc.preservedAt)} messageId=${doc.messageId.ifBlank { "-" }}",
      )
    }
  }

  private fun mediaLabel(message: String, fileName: String): String {
    val body = NoticeDocumentMatch.bodyOf(message)
      .replace(Regex("\\s+"), " ")
      .trim()
      .take(80)
    if (fileName.isNotEmpty()) {
      return body.replace(fileName, fileName).take(80)
    }
    return body.ifBlank { "-" }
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

  data class DiagnosticDocHit(
    val name: String,
    val moment: Long,
    val sameAccount: Boolean,
    val rejectReason: String,
  )
}
