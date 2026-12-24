package br.com.otherside.notificationcapture

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal sealed class VideoSave {
  data class Saved(val media: PreservedAudio) : VideoSave()
  object NoBytes : VideoSave()
  object Unreadable : VideoSave()
  object NotVideo : VideoSave()
  object None : VideoSave()
}

internal data class MediaWrite(
  val media: PreservedAudio? = null,
  val empty: Boolean = false,
  val notVideo: Boolean = false,
)

/**
 * Preserva notas de voz, fotos e documentos do WhatsApp copiando o arquivo para o armazenamento
 * privado do OtherSide assim que ele aparece no disco — antes que o WhatsApp o apague. Nunca envia
 * nada para fora do aparelho: tudo é cópia local.
 *
 * Só funciona no Android 11+ (R) com acesso a todos os arquivos (MANAGE_EXTERNAL_STORAGE),
 * porque a pasta de mídia do WhatsApp vive sob Android/media/com.whatsapp e exige esse acesso
 * para ser lida por outro app.
 */
internal object WhatsAppAudioPreserver {
  /**
   * Vídeo desligado: não copia, não busca, não varre MediaStore/pastas de vídeo.
   * Avisos de vídeo continuam só como texto na lista de mensagens.
   * Arquivos já salvos e o Drive não são apagados.
   */
  const val VIDEO_CAPTURE_ENABLED = false

  private const val TAG = "OtherSideAudio"
  private const val DEST_DIR = "preserved_audio"
  private const val THUMB_DIR = "preserved_thumb"
  private const val THUMB_TARGET_PX = 320

  /** No primeiro start copiamos o que chegou recentemente; o resto é apenas observado ao vivo. */
  private const val INITIAL_SCAN_WINDOW_MS = 14L * 24 * 60 * 60 * 1000

  /** Teto de segurança para a enumeração do backup completo. */
  private const val MAX_LIST = 20000

  /** Gravado na primeira listagem de backup com pastas accounts; não é apagado ao atualizar o app. */
  private const val ACCOUNTS_BACKUP_CUTOFF_FILE = "accounts-backup-cutoff.txt"

  private val AUDIO_EXTENSIONS = setOf("opus", "oga", "ogg", "m4a", "aac", "mp3", "amr", "wav")
  private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
  private val DOCUMENT_EXTENSIONS = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt", "zip",
  )
  // Vídeo na pasta do WhatsApp sobe direto no Drive (é pesado) e não entra nesta varredura.
  // O anexo que vem no próprio aviso é outra coisa: é copiado na hora, senão some com o apagar.
  private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp")
  private const val VIDEO_NOTIFY_DEBOUNCE_MS = 3_000L

  // Documentos também entram no observador ao vivo: se o remetente apagar depois do download,
  // a cópia local já existe para o Drive e a aba Docs. Private/Sent entram via walkTopDown
  // e também listados à parte (alguns aparelhos só criam a subpasta).
  private val DOCUMENT_RELATIVE_ROOTS = listOf(
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Private",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/Sent",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Documents",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Documents/Private",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Documents/Sent",
    "WhatsApp/Media/WhatsApp Documents",
    "WhatsApp/Media/WhatsApp Documents/Private",
    "WhatsApp/Media/WhatsApp Documents/Sent",
    "WhatsApp Business/Media/WhatsApp Documents",
    "WhatsApp Business/Media/WhatsApp Documents/Private",
    "WhatsApp Business/Media/WhatsApp Documents/Sent",
  )

  /** PDF às vezes cai em Download em vez da pasta WhatsApp Documents. */
  private val DOWNLOAD_DOCUMENT_RELATIVE_ROOTS = listOf(
    "Download",
    "Downloads",
    "Download/WhatsApp",
    "Downloads/WhatsApp",
  )

  private val CANDIDATE_RELATIVE_ROOTS = listOf(
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Private",
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Voice Notes",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Audio",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images/Private",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images/Sent",
    // Caminhos legados (aparelhos atualizados de versões antigas do WhatsApp).
    "WhatsApp/Media/WhatsApp Voice Notes",
    "WhatsApp/Media/WhatsApp Audio",
    "WhatsApp/Media/WhatsApp Images",
    "WhatsApp/Media/WhatsApp Images/Private",
    "WhatsApp/Media/WhatsApp Images/Sent",
    "WhatsApp Business/Media/WhatsApp Voice Notes",
    "WhatsApp Business/Media/WhatsApp Audio",
    "WhatsApp Business/Media/WhatsApp Images",
    "WhatsApp Business/Media/WhatsApp Images/Private",
    "WhatsApp Business/Media/WhatsApp Images/Sent",
  )

  private val VIDEO_RELATIVE_ROOTS = listOf(
    "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video",
    "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video",
    "WhatsApp/Media/WhatsApp Video",
    "WhatsApp Business/Media/WhatsApp Video",
  )

  /** Só para o estado em memória abaixo. Nunca segure esta trava lendo disco: [start] roda na abertura do app. */
  private val lock = Any()
  /** Registro dos observadores. Percorre as pastas do WhatsApp e pode demorar segundos. */
  private val observerLock = Any()
  private val pendingNoticeVideos = ArrayList<NoticeVideoMatch.Notice>()
  private val pendingNoticeDocuments = ArrayList<NoticeDocumentMatch.Notice>()
  private val pendingNoticeImages = ArrayList<NoticeImageMatch.Notice>()
  private var noticeRetryUntil = 0L
  private var documentRetryUntil = 0L
  private var imageRetryUntil = 0L
  private val worker = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "otherside-media-worker").apply { isDaemon = true }
  }
  private val videoWorker = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "otherside-video-worker").apply { isDaemon = true }
  }
  /** Busca de PDF por nome/MediaStore não pode engolir a fila de fotos do worker. */
  private val documentWorker = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "otherside-document-worker").apply { isDaemon = true }
  }
  private val observers = mutableListOf<RecursiveFileObserver>()
  private val observedPaths = HashSet<String>()
  @Volatile
  private var lastVideoNotifyAt = 0L
  private val scanQueued = AtomicBoolean(false)
  private val videoSeekQueued = AtomicBoolean(false)
  private val documentSeekQueued = AtomicBoolean(false)
  private val imageSeekQueued = AtomicBoolean(false)
  @Volatile
  private var lastPreserverError: String = ""
  private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
    Thread(runnable, "otherside-voice-scan").apply { isDaemon = true }
  }
  private const val SCAN_BATCH = 40
  private const val QUICK_SETTLE_MS = 3_000L
  private const val SETTLE_MS = 15_000L
  private const val MAX_LIVE_VIDEO_BYTES = 100L * 1024 * 1024
  /** Vídeos por varredura: o restante fica para a próxima. PDF/áudio não esperam a fila. */
  private const val MAX_VIDEOS_PER_RECOVERY_SCAN = 20

  /** Android 11+ com acesso a todos os arquivos concedido. */
  fun isSupported(): Boolean = runCatching {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
  }.getOrDefault(false)

  fun start(context: Context) {
    val appContext = context.applicationContext
    if (VIDEO_CAPTURE_ENABLED) {
      scheduleNoticeVideoRetries(appContext)
      queueStoredVideoSeek(appContext)
    }
    scheduleNoticeDocumentRetries(appContext)
    queueStoredDocumentSeek(appContext)
    scheduleNoticeImageRetries(appContext)
    queueStoredImageSeek(appContext)
    // Observadores e varredura de recuperação correm sempre fora da thread de UI/JS.
    if (!scanQueued.compareAndSet(false, true)) return
    worker.execute {
      try {
        if (isSupported()) {
          val roots = ensureObservers(appContext)
          if (roots.isNotEmpty()) scanExisting(appContext, roots)
          scanDownloadDocuments(appContext)
        }
        // MediaStore complementa o FileObserver (FUSE/inotify perde eventos) e cobre
        // aparelhos sem MANAGE_EXTERNAL_STORAGE mas com READ_MEDIA_*.
        scanMediaStoreFallback(appContext)
        stampPendingImagesFromIndex(appContext)
      } catch (error: Exception) {
        lastPreserverError = "${error.javaClass.simpleName}: ${error.message}"
        Log.e(TAG, "Falha na varredura de mídia", error)
      } finally {
        scanQueued.set(false)
      }
    }
  }

  private fun queueStoredVideoSeek(appContext: Context) {
    if (!videoSeekQueued.compareAndSet(false, true)) return
    videoWorker.execute {
      try {
        seekStoredNoticeVideos(appContext)
      } finally {
        videoSeekQueued.set(false)
      }
    }
  }

  private fun queueStoredDocumentSeek(appContext: Context) {
    if (!documentSeekQueued.compareAndSet(false, true)) return
    documentWorker.execute {
      try {
        seekStoredNoticeDocuments(appContext)
      } catch (error: Exception) {
        lastPreserverError = "documentSeek: ${error.javaClass.simpleName}: ${error.message}"
        Log.e(TAG, "Falha na busca de documentos", error)
      } finally {
        documentSeekQueued.set(false)
      }
    }
  }

  private fun queueStoredImageSeek(appContext: Context) {
    if (!imageSeekQueued.compareAndSet(false, true)) return
    worker.execute {
      try {
        seekStoredNoticeImages(appContext)
      } catch (error: Exception) {
        lastPreserverError = "imageSeek: ${error.javaClass.simpleName}: ${error.message}"
        Log.e(TAG, "Falha na busca de fotos", error)
      } finally {
        imageSeekQueued.set(false)
      }
    }
  }

  private fun ensureObservers(appContext: Context): List<File> = synchronized(observerLock) {
    val roots = existingRoots()
    roots.forEach { root ->
      if (!observedPaths.add(root.absolutePath)) return@forEach
      RecursiveFileObserver(root) { file -> submit(appContext, file) }
        .also { it.start() }
        .let(observers::add)
    }
    roots
  }

  fun stop() = synchronized(observerLock) {
    observers.forEach { it.stop() }
    observers.clear()
    observedPaths.clear()
  }

  private fun existingRoots(): List<File> {
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return emptyList()
    val relatives = CANDIDATE_RELATIVE_ROOTS + DOCUMENT_RELATIVE_ROOTS +
      accountMediaRelativeRoots(base) +
      if (VIDEO_CAPTURE_ENABLED) VIDEO_RELATIVE_ROOTS else emptyList()
    return relatives
      .distinct()
      .map { File(base, it) }
      .filter { it.isDirectory }
  }

  /**
   * Contas secundárias do WhatsApp (ex.: accounts/1001) guardam mídia fora da pasta
   * Media padrão — o Diagnóstico 1.0.30 mostrou IMG sob accounts/1001 no MediaStore.
   */
  private fun accountMediaRelativeRoots(base: File): List<String> {
    val out = ArrayList<String>()
    for (pkgDir in listOf(
      "Android/media/com.whatsapp/WhatsApp/accounts",
      "Android/media/com.whatsapp.w4b/WhatsApp Business/accounts",
    )) {
      val accounts = File(base, pkgDir)
      if (!accounts.isDirectory) continue
      val children = accounts.listFiles() ?: continue
      for (account in children) {
        if (!account.isDirectory) continue
        val media = File(account, "Media")
        if (!media.isDirectory) continue
        for (sub in listOf(
          "WhatsApp Images",
          "WhatsApp Images/Private",
          "WhatsApp Images/Sent",
          "WhatsApp Documents",
          "WhatsApp Documents/Private",
          "WhatsApp Documents/Sent",
          "WhatsApp Voice Notes",
          "WhatsApp Audio",
          "WhatsApp Video",
        )) {
          if (File(media, sub).isDirectory) {
            out.add("$pkgDir/${account.name}/Media/$sub")
          }
        }
      }
    }
    return out
  }

  /**
   * Copia o que já está no disco dentro da janela recente.
   * Documentos/áudios/fotos primeiro: a cópia em massa de vídeos (#48) no mesmo
   * worker fazia a fila engolir PDF novos e o FileObserver nunca processava a tempo.
   */
  private fun scanExisting(context: Context, roots: List<File>) {
    val now = System.currentTimeMillis()
    var sawVideo = false
    val missingMedia = ArrayList<File>()
    val missingVideo = ArrayList<File>()
    roots.forEach { root ->
      runCatching {
        // Bounded: sort da árvore inteira de Images matava o worker (Android 17 / SM-S948B).
        val newest = RecentMediaFiles.newest(
          root = root,
          limit = 200,
          maxVisit = RecentMediaFiles.RECOVERY_MAX_VISIT_PER_ROOT,
        ) { file ->
          file.isFile && includeInRecoveryScan(file, now) && isAnyMedia(file.name)
        }
        if (newest.error != null) {
          lastPreserverError = "scanExisting ${root.name}: ${newest.error}"
        }
        for (file in newest.files) {
          if (isVideo(file.name)) {
            if (!VIDEO_CAPTURE_ENABLED) continue
            sawVideo = true
            if (file.length() <= MAX_LIVE_VIDEO_BYTES &&
              !PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length()) &&
              !PreservedAudioStore.hasSameNameAndSize(
                context,
                file.name,
                file.length(),
                packageOf(file.absolutePath),
                originOf(file.absolutePath),
              )
            ) {
              missingVideo.add(file)
            }
          } else if (
            isMedia(file.name) &&
            !PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length()) &&
            !PreservedAudioStore.hasSameNameAndSize(
              context,
              file.name,
              file.length(),
              packageOf(file.absolutePath),
              originOf(file.absolutePath),
            )
          ) {
            missingMedia.add(file)
          }
        }
      }.onFailure { error ->
        lastPreserverError = "scanExisting ${root.name}: ${RecentMediaFiles.formatError(error)}"
      }
    }
    if (sawVideo) notifyVideoReady()
    // Documentos (e demais isMedia) antes dos vídeos — PDF leve não espera 100 MB×N.
    val ordered = ArrayList<File>(missingMedia.size + missingVideo.size)
    ordered.addAll(missingMedia.sortedByDescending { recoveryStamp(it) })
    ordered.addAll(missingVideo.sortedByDescending { recoveryStamp(it) })
    if (ordered.isEmpty()) return

    val perKind = HashMap<String, Int>()
    val toCopy = ordered.filter { file ->
      val kind = kindOf(file.name)
      val used = perKind[kind] ?: 0
      val limit = when (kind) {
        // Por varredura: o resto entra na próxima abertura; evita prender o worker.
        PreservedAudio.KIND_VIDEO -> MAX_VIDEOS_PER_RECOVERY_SCAN
        else -> PreservedMediaCap.DEFAULT_LIMITS[kind] ?: 0
      }
      if (used >= limit) return@filter false
      perKind[kind] = used + 1
      true
    }

    var copiedVideo = false
    toCopy.chunked(SCAN_BATCH).forEach { batch ->
      val copied = batch.mapNotNull { copyToApp(context, it) }
      if (copied.any { it.kind == PreservedAudio.KIND_VIDEO }) copiedVideo = true
      val saved = PreservedAudioStore.saveAll(context, copied)
      saved.firstOrNull()?.let { OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(it) }
    }
    // Vídeos copiados na recuperação precisam religar os cartões (status + messageId).
    if (copiedVideo) queueStoredVideoSeek(context)
  }

  /** PDF baixado hoje costuma manter o mtime antigo do boleto; creationTime / DATE_ADDED salvam. */
  private fun recoveryStamp(file: File): Long =
    fileTimeStamps(file).maxOrNull()?.takeIf { it > 0L } ?: file.lastModified()

  /**
   * Lê fotos e áudios recentes do WhatsApp no MediaStore quando READ_MEDIA_* está ativo.
   * Complementa o FileObserver (com ou sem MANAGE_EXTERNAL_STORAGE).
   */
  private fun scanMediaStoreFallback(context: Context) {
    if (canReadMediaImages(context)) {
      val imageCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
      }
      scanMediaStoreCollection(context, imageCollection, PreservedAudio.KIND_IMAGE)
    }
    if (canReadMediaAudio(context)) {
      val audioCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
      }
      scanMediaStoreCollection(context, audioCollection, PreservedAudio.KIND_AUDIO)
    }
    if (VIDEO_CAPTURE_ENABLED && canReadMediaVideo(context)) {
      val videoCollection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
      } else {
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
      }
      scanMediaStoreCollection(context, videoCollection, PreservedAudio.KIND_VIDEO)
    }
    // PDF não entra em Images/Audio/Video. Files + Downloads cobrem WhatsApp Documents e Download/.
    if (canReadDocuments(context)) {
      scanDocumentMediaStore(context)
    }
  }

  /** Pastas Download/: o WhatsApp às vezes grava o PDF fora de WhatsApp Documents. */
  private fun scanDownloadDocuments(context: Context) {
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return
    val now = System.currentTimeMillis()
    val missing = ArrayList<File>()
    for (relative in DOWNLOAD_DOCUMENT_RELATIVE_ROOTS) {
      val root = File(base, relative)
      if (!root.isDirectory) continue
      runCatching {
        root.walkTopDown()
          .filter {
            it.isFile && isDocument(it.name) && includeInRecoveryScan(it, now) &&
              !PreservedAudioStore.hasSameFile(context, it.absolutePath, it.length()) &&
              !PreservedAudioStore.hasSameNameAndSize(
                context,
                it.name,
                it.length(),
                packageOf(it.absolutePath),
                originOf(it.absolutePath),
              )
          }
          .forEach(missing::add)
      }
    }
    if (missing.isEmpty()) return
    missing.sortByDescending { recoveryStamp(it) }
    val limit = PreservedMediaCap.DEFAULT_LIMITS[PreservedAudio.KIND_DOCUMENT] ?: 500
    missing.take(limit).chunked(SCAN_BATCH).forEach { batch ->
      val copied = batch.mapNotNull { copyToApp(context, it) }
      val saved = PreservedAudioStore.saveAll(context, copied)
      saved.firstOrNull()?.let { OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(it) }
    }
  }

  private fun scanDocumentMediaStore(context: Context) {
    val collections = ArrayList<Uri>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      collections.add(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL))
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
          collections.add(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL))
        }
      }
    } else {
      collections.add(MediaStore.Files.getContentUri("external"))
    }
    for (collection in collections.distinct()) {
      scanMediaStoreCollection(context, collection, PreservedAudio.KIND_DOCUMENT)
    }
  }

  private fun canReadDocuments(context: Context): Boolean = when {
    isSupported() -> true
    Build.VERSION.SDK_INT >= 33 ->
      // Sem READ_MEDIA_* para PDF: só com todos os arquivos, ou o Files se o sistema permitir.
      granted(context, Manifest.permission.READ_EXTERNAL_STORAGE) || isSupported()
    else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

  private fun scanMediaStoreCollection(context: Context, collection: Uri, kind: String) {
    val now = System.currentTimeMillis()
    val cutoffSec = (now - INITIAL_SCAN_WINDOW_MS) / 1000L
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
    val selection = "${MediaStore.MediaColumns.DATE_ADDED} >= ? OR ${MediaStore.MediaColumns.DATE_MODIFIED} >= ?"
    val args = arrayOf(cutoffSec.toString(), cutoffSec.toString())
    val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
    val cursor = runCatching {
      context.contentResolver.query(collection, projection.toTypedArray(), selection, args, sort)
    }.getOrNull() ?: return
    val limit = (PreservedMediaCap.DEFAULT_LIMITS[kind] ?: 200).coerceAtMost(200)
    var copiedCount = 0
    cursor.use { rows ->
      val idCol = rows.getColumnIndex(MediaStore.MediaColumns._ID)
      val nameCol = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
      val sizeCol = rows.getColumnIndex(MediaStore.MediaColumns.SIZE)
      val modifiedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
      val addedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
      val dataCol = rows.getColumnIndex(MediaStore.MediaColumns.DATA)
      val relativeCol = rows.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
      if (idCol < 0 || nameCol < 0) return@use
      while (rows.moveToNext() && copiedCount < limit) {
        val name = rows.getString(nameCol)?.trim().orEmpty()
        val size = if (sizeCol >= 0) rows.getLong(sizeCol) else 0L
        if (name.isEmpty() || size <= 0L) continue
        if (kind == PreservedAudio.KIND_IMAGE && !isImage(name)) continue
        if (kind == PreservedAudio.KIND_AUDIO && !isAudio(name)) continue
        if (kind == PreservedAudio.KIND_VIDEO && !isVideo(name)) continue
        if (kind == PreservedAudio.KIND_DOCUMENT && !isDocument(name)) continue
        if (kind == PreservedAudio.KIND_VIDEO && size > MAX_LIVE_VIDEO_BYTES) continue
        val data = if (dataCol >= 0) rows.getString(dataCol).orEmpty() else ""
        val relative = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
        val path = data.ifBlank { relative.trimEnd('/', '\\') + "/" + name }
        val pathOk = when (kind) {
          PreservedAudio.KIND_DOCUMENT -> isDocumentMediaStorePath(path)
          else -> isWhatsAppMediaStorePath(path)
        }
        if (!pathOk) continue
        // Documento: DATE_ADDED recente com mtime antigo (boleto) ainda entra na janela.
        if (kind == PreservedAudio.KIND_DOCUMENT) {
          val modifiedAt = if (modifiedCol >= 0) rows.getLong(modifiedCol) * 1000L else 0L
          val addedAt = if (addedCol >= 0) rows.getLong(addedCol) * 1000L else 0L
          val stamp = maxOf(modifiedAt, addedAt)
          if (stamp > 0L && !includeInRecoveryScan(stamp, size, now)) continue
        }
        val pkg = packageOf(path)
        val origin = originOf(path)
        if (PreservedAudioStore.hasSameNameAndSize(context, name, size, pkg, origin)) continue
        val modifiedAt = if (modifiedCol >= 0) rows.getLong(modifiedCol) * 1000L else 0L
        val addedAt = if (addedCol >= 0) rows.getLong(addedCol) * 1000L else 0L
        val moment = maxOf(modifiedAt, addedAt).takeIf { it > 0L } ?: now
        val uri = ContentUris.withAppendedId(collection, rows.getLong(idCol))
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: continue
        val mimeType = when (kind) {
          PreservedAudio.KIND_IMAGE -> "image/*"
          PreservedAudio.KIND_VIDEO -> "video/*"
          PreservedAudio.KIND_DOCUMENT -> "application/octet-stream"
          else -> "audio/*"
        }
        val incoming = IncomingAudio(
          uri = uri.toString(),
          mimeType = mimeType,
          packageName = pkg,
          receivedAt = moment,
          messageId = "",
          kind = kind,
          origin = origin,
        )
        val written = writeNotificationMedia(context, incoming, name, stream)
        if (written.media != null) copiedCount++
      }
    }
  }

  private fun isWhatsAppMediaStorePath(path: String): Boolean {
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    return lower.contains("whatsapp")
  }

  /** WhatsApp Documents / Private / Sent, ou Download(s) onde o PDF às vezes cai. */
  private fun isDocumentMediaStorePath(path: String): Boolean {
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    if (lower.contains("whatsapp")) return true
    return lower.contains("/download/") ||
      lower.contains("/downloads/") ||
      lower.startsWith("download/") ||
      lower.startsWith("downloads/")
  }

  private fun canReadMediaImages(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 33 -> granted(context, Manifest.permission.READ_MEDIA_IMAGES)
    else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

  private fun canReadMediaAudio(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 33 -> granted(context, Manifest.permission.READ_MEDIA_AUDIO)
    else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

  private fun canReadMediaVideo(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 33 -> granted(context, Manifest.permission.READ_MEDIA_VIDEO)
    else -> granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
  }

  private fun submit(context: Context, file: File) {
    if (isVideo(file.name)) {
      if (!VIDEO_CAPTURE_ENABLED) return
      videoWorker.execute {
        if (!file.isFile || file.length() <= 0L) return@execute
        notifyVideoReady()
        val matched = pendingNoticeFor(file)
        if (matched != null) {
          val saved = preserveNoticeVideo(context, file, matched)
          if (saved != null) {
            markNoticeVideoSaved(context, matched)
            return@execute
          }
          // Aviso pendente não copiou este arquivo: preserva na mesma e carimba o cartão.
        }
        if (file.length() <= MAX_LIVE_VIDEO_BYTES) {
          preserveLiveVideo(context, file, matched)
        }
      }
      return
    }
    worker.execute {
      preserve(context, file)
      if (isDocument(file.name)) {
        stampPendingDocumentForFile(context, file)
      } else if (isImage(file.name)) {
        stampPendingImageForFile(context, file)
      }
    }
  }

  private fun preserveLiveVideo(
    context: Context,
    file: File,
    notice: NoticeVideoMatch.Notice? = null,
  ) {
    if (!isVideo(file.name) || !file.isFile || file.length() <= 0L) return
    val pkg = packageOf(file.absolutePath)
    val origin = originOf(file.absolutePath)
    val existing = when {
      PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length()) ->
        findByPath(context, file.absolutePath, file.length())
      PreservedAudioStore.hasSameNameAndSize(context, file.name, file.length(), pkg, origin) ->
        PreservedAudioStore.findByNameAndSize(context, file.name, file.length(), pkg, origin)
      else -> null
    }
    val media = existing ?: copyToApp(context, file)?.also { copied ->
      if (!PreservedAudioStore.save(context, copied)) return
      OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(copied)
    } ?: return
    val matched = notice ?: pendingNoticeFor(file)
    if (matched != null) {
      stampNoticeLink(context, media, matched)
      markNoticeVideoSaved(context, matched)
    }
  }

  private fun markNoticeVideoSaved(context: Context, notice: NoticeVideoMatch.Notice) {
    val updated = OtherSideNotificationStore.updateAudioStatus(
      context,
      notice.id,
      AudioAttachmentDiagnostics.SAVED,
    )
    if (updated != null) {
      OtherSideNotificationCaptureModule.getInstance()?.emitNotification(updated)
    }
    if (notice.slots <= 1) {
      synchronized(lock) { pendingNoticeVideos.removeAll { it.id == notice.id } }
    }
  }

  /**
   * O aviso falou de um vídeo e não incluiu o arquivo. Procura o que o WhatsApp
   * já baixou (pasta e MediaStore) agora, e de novo enquanto o download pode terminar.
   * A lista em memória morre com o processo; a próxima abertura relê os avisos gravados.
   */
  fun watchForNoticeVideos(context: Context, notices: List<NoticeVideoMatch.Notice>) {
    if (!VIDEO_CAPTURE_ENABLED || notices.isEmpty()) return
    val appContext = context.applicationContext
    rememberNoticeVideos(notices)
    scheduleNoticeVideoRetries(appContext)
    videoWorker.execute { seekNoticeVideos(appContext, notices) }
  }

  private fun rememberNoticeVideos(notices: List<NoticeVideoMatch.Notice>) {
    synchronized(lock) {
      val oldest = notices.minOf { it.receivedAt } - NoticeVideoMatch.LATER_AFTER_MS
      pendingNoticeVideos.removeAll { it.receivedAt < oldest }
      for (notice in notices) {
        if (pendingNoticeVideos.none { it.id == notice.id }) pendingNoticeVideos.add(notice)
      }
    }
  }

  private fun scheduleNoticeVideoRetries(context: Context) {
    val appContext = context.applicationContext
    val now = System.currentTimeMillis()
    synchronized(lock) {
      if (noticeRetryUntil > now) return
      noticeRetryUntil = now + NoticeVideoMatch.RETRY_DELAYS_MS.last()
    }
    for (delay in NoticeVideoMatch.RETRY_DELAYS_MS) {
      scheduler.schedule({
        queueStoredVideoSeek(appContext)
        if (delay == NoticeVideoMatch.RETRY_DELAYS_MS.last()) {
          synchronized(lock) { noticeRetryUntil = 0L }
        }
      }, delay, TimeUnit.MILLISECONDS)
    }
  }

  private fun seekStoredNoticeVideos(context: Context) {
    WhatsAppSystemNotice.materializeOutgoing(context)
    val now = System.currentTimeMillis()
    val notices = OtherSideNotificationStore.getAll(context).mapNotNull { record ->
      if (WhatsAppSystemNotice.isHiddenProgress(record)) return@mapNotNull null
      val videoNotice = record.attachmentKind == PreservedAudio.KIND_VIDEO ||
        NotificationVideo.isVideoNotice(record.message)
      if (!NoticeVideoMatch.needsLookup(record.audioStatus, videoNotice, record.receivedAt, now)) {
        return@mapNotNull null
      }
      NoticeVideoMatch.Notice(
        record.packageName,
        record.receivedAt,
        record.id,
        outgoing = record.outgoing,
        slots = if (record.outgoing) WhatsAppSystemNotice.videoSlots(record.message) else 1,
      )
    }
    if (notices.isEmpty()) return
    rememberNoticeVideos(notices)
    seekNoticeVideos(context, notices)
  }

  private fun pendingNoticeFor(file: File): NoticeVideoMatch.Notice? {
    val notices = synchronized(lock) { pendingNoticeVideos.toList() }
    if (notices.isEmpty() || file.length() <= 0L) return null
    val now = System.currentTimeMillis()
    val stamp = NoticeVideoMatch.bestStamp(
      notices.map { it.receivedAt }.toLongArray(),
      longArrayOf(file.lastModified(), now),
      NoticeVideoMatch.BEFORE_MS,
      NoticeVideoMatch.LATER_AFTER_MS,
    )
    if (stamp <= 0L) return null
    val candidate = NoticeVideoMatch.Candidate(file.absolutePath, stamp, file.length())
    return NoticeVideoMatch.assign(notices, listOf(candidate), NoticeVideoMatch.LATER_AFTER_MS)
      .firstOrNull()
      ?.first
  }

  private data class VideoHit(
    val path: String,
    val modifiedAt: Long,
    val sizeBytes: Long,
    val file: File?,
    val contentUri: String?,
    val displayName: String,
  )

  internal fun seekNoticeVideos(context: Context, notices: List<NoticeVideoMatch.Notice>) {
    if (notices.isEmpty()) return
    val afterMs = NoticeVideoMatch.LATER_AFTER_MS
    val hits = LinkedHashMap<String, VideoHit>()
    val noticeTimes = notices.map { it.receivedAt }.toLongArray()
    for (file in videoFilesInWindow(context, notices, afterMs)) {
      val stamp = NoticeVideoMatch.bestStamp(
        noticeTimes,
        fileTimeStampsForNotice(context, file),
        NoticeVideoMatch.BEFORE_MS,
        afterMs,
      )
      if (stamp <= 0L) continue
      hits.putIfAbsent(
        file.absolutePath,
        VideoHit(file.absolutePath, stamp, file.length(), file, null, file.name),
      )
    }
    for (hit in videoHitsFromMediaStore(context, notices, afterMs)) {
      val current = hits[hit.path]
      if (current == null) {
        hits[hit.path] = hit
      } else if (current.contentUri == null && hit.contentUri != null) {
        hits[hit.path] = current.copy(contentUri = hit.contentUri)
      }
    }
    val candidates = hits.values.map { hit ->
      NoticeVideoMatch.Candidate(hit.path, hit.modifiedAt, hit.sizeBytes)
    }
    val assigned = NoticeVideoMatch.assign(notices, candidates, afterMs)
    val savedCounts = HashMap<String, Int>()
    for ((notice, candidate) in assigned) {
      val hit = hits[candidate.path] ?: continue
      val saved = when {
        hit.file != null && hit.file.isFile && hit.file.length() > 0L ->
          preserveNoticeVideo(context, hit.file, notice)
        !hit.contentUri.isNullOrBlank() -> preserveNoticeContent(context, hit, notice)
        else -> null
      }
      if (saved != null) savedCounts[notice.id] = (savedCounts[notice.id] ?: 0) + 1
    }
    val now = System.currentTimeMillis()
    val folderReadable = isSupported()
    val searchable = NoticeVideoMatch.canSearchVideos(folderReadable, videoAccess(context))
    for (notice in notices) {
      val complete = (savedCounts[notice.id] ?: 0) >= notice.slots.coerceAtLeast(1)
      val status = if (complete) {
        AudioAttachmentDiagnostics.SAVED
      } else {
        NoticeVideoMatch.reason(searchable, folderReadable, now, notice.receivedAt)
      }
      val updated = OtherSideNotificationStore.updateAudioStatus(context, notice.id, status)
      if (updated != null) {
        OtherSideNotificationCaptureModule.getInstance()?.emitNotification(updated)
      }
      if (complete) {
        synchronized(lock) { pendingNoticeVideos.removeAll { it.id == notice.id } }
      }
    }
  }

  internal fun copyAssignedNoticeVideos(
    context: Context,
    notices: List<NoticeVideoMatch.Notice>,
    files: List<File>,
    afterMs: Long = NoticeVideoMatch.AFTER_MS,
  ): List<PreservedAudio> {
    val candidates = files.map { file ->
      NoticeVideoMatch.Candidate(file.absolutePath, file.lastModified(), file.length())
    }
    val assigned = NoticeVideoMatch.assign(notices, candidates, afterMs)
    return assigned.mapNotNull { (notice, candidate) ->
      preserveNoticeVideo(context, File(candidate.path), notice)
    }
  }

  private fun videoFilesInWindow(
    context: Context,
    notices: List<NoticeVideoMatch.Notice>,
    afterMs: Long,
  ): List<File> {
    if (!isSupported() || notices.isEmpty()) return emptyList()
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return emptyList()
    val start = notices.minOf { it.receivedAt } - NoticeVideoMatch.BEFORE_MS
    val end = notices.maxOf { it.receivedAt } + afterMs
    val found = ArrayList<File>()
    for (relative in VIDEO_RELATIVE_ROOTS) {
      val root = File(base, relative)
      if (!root.isDirectory || root.list() == null) continue
      val sample = root.absolutePath + "/clip.mp4"
      if (!sample.lowercase(Locale.ROOT).contains("whatsapp video")) continue
      if (notices.none { packageOf(sample) == NoticeVideoMatch.accountOf(it.packageName) }) continue
      runCatching {
        root.walkTopDown()
          .filter { file ->
            file.isFile &&
              isVideo(file.name) &&
              file.length() > 0L &&
              // mtime antigo (horário de quem enviou) + DATE_ADDED recente ainda entra.
              fileTimeStampsForNotice(context, file).any { it in start..end }
          }
          .forEach(found::add)
      }
    }
    return found
  }

  private fun fileTimeStamps(file: File): LongArray {
    val modified = file.lastModified()
    // creationTime mesmo abaixo do API 26 quando o java.nio está disponível (teste JVM / desugar).
    val created = runCatching {
      Files.readAttributes(file.toPath(), BasicFileAttributes::class.java).creationTime().toMillis()
    }.getOrDefault(0L)
    return if (created > 0L && created != modified) longArrayOf(modified, created) else longArrayOf(modified)
  }

  /**
   * WhatsApp costuma guardar no arquivo o horário de quem enviou. A data de entrada no
   * MediaStore (DATE_ADDED) é a que cai na janela do aviso — sem ela o cartão diz
   * "ainda não baixado" com o vídeo já no disco.
   */
  private fun fileTimeStampsForNotice(context: Context, file: File): LongArray {
    val base = fileTimeStamps(file)
    val added = mediaStoreAddedAt(context, file)
    return if (added > 0L && base.none { it == added }) base + added else base
  }

  private fun mediaStoreAddedAt(context: Context, file: File): Long {
    if (videoAccess(context) != NoticeVideoMatch.VideoAccess.FULL && !isSupported()) return 0L
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
      MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }
    val projection = arrayOf(MediaStore.MediaColumns.DATE_ADDED)
    val absolute = file.absolutePath
    val name = file.name
    val cursor = runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.contentResolver.query(
          collection,
          projection,
          "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
          arrayOf(name),
          null,
        )
      } else {
        context.contentResolver.query(
          collection,
          projection,
          "${MediaStore.MediaColumns.DATA} = ?",
          arrayOf(absolute),
          null,
        )
      }
    }.getOrNull() ?: return 0L
    cursor.use { rows ->
      val addedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
      if (addedCol < 0 || !rows.moveToFirst()) return 0L
      val added = rows.getLong(addedCol)
      return if (added > 0L) added * 1000L else 0L
    }
  }

  private fun videoHitsFromMediaStore(
    context: Context,
    notices: List<NoticeVideoMatch.Notice>,
    afterMs: Long,
  ): List<VideoHit> {
    if (notices.isEmpty()) return emptyList()
    if (videoAccess(context) != NoticeVideoMatch.VideoAccess.FULL && !isSupported()) return emptyList()
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    } else {
      MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }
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
    val start = (notices.minOf { it.receivedAt } - NoticeVideoMatch.BEFORE_MS) / 1000L
    val end = (notices.maxOf { it.receivedAt } + afterMs) / 1000L
    val modified = MediaStore.MediaColumns.DATE_MODIFIED
    val added = MediaStore.MediaColumns.DATE_ADDED
    val selection = "($modified >= ? AND $modified <= ?) OR ($added >= ? AND $added <= ?)"
    val window = start.toString()
    val windowEnd = end.toString()
    val args = arrayOf(window, windowEnd, window, windowEnd)
    val cursor = runCatching {
      context.contentResolver.query(collection, projection.toTypedArray(), selection, args, null)
    }.getOrNull() ?: return emptyList()
    val times = notices.map { it.receivedAt }.toLongArray()
    val found = ArrayList<VideoHit>()
    cursor.use { rows ->
      val idCol = rows.getColumnIndex(MediaStore.MediaColumns._ID)
      val nameCol = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
      val sizeCol = rows.getColumnIndex(MediaStore.MediaColumns.SIZE)
      val modifiedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
      val addedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
      val dataCol = rows.getColumnIndex(MediaStore.MediaColumns.DATA)
      val relativeCol = rows.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
      if (nameCol < 0) return@use
      while (rows.moveToNext()) {
        val name = rows.getString(nameCol)?.trim().orEmpty()
        val size = if (sizeCol >= 0) rows.getLong(sizeCol) else 0L
        val modifiedAt = if (modifiedCol >= 0) rows.getLong(modifiedCol) * 1000L else 0L
        val addedAt = if (addedCol >= 0) rows.getLong(addedCol) * 1000L else 0L
        val data = if (dataCol >= 0) rows.getString(dataCol).orEmpty() else ""
        val relative = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
        val path = when {
          data.isNotBlank() -> data
          relative.isNotBlank() && name.isNotBlank() -> {
            @Suppress("DEPRECATION")
            val base = Environment.getExternalStorageDirectory()
            if (base == null) "" else File(base, relative.trimEnd('/', '\\') + "/" + name).absolutePath
          }
          else -> ""
        }
        if (path.isBlank() || size <= 0L) continue
        if (notices.none { NoticeVideoMatch.accepts(it, path) }) continue
        val stamp = NoticeVideoMatch.bestStamp(
          times,
          longArrayOf(modifiedAt, addedAt),
          NoticeVideoMatch.BEFORE_MS,
          afterMs,
        )
        if (stamp <= 0L) continue
        val file = File(path)
        val readable = file.isFile && file.length() > 0L
        val uri = if (idCol >= 0 && !rows.isNull(idCol)) {
          ContentUris.withAppendedId(collection, rows.getLong(idCol)).toString()
        } else {
          null
        }
        if (!readable && uri.isNullOrBlank()) continue
        found.add(
          VideoHit(
            path = path,
            modifiedAt = stamp,
            sizeBytes = if (readable) file.length() else size,
            file = if (readable) file else null,
            contentUri = uri,
            displayName = name.ifBlank { file.name },
          ),
        )
      }
    }
    return found
  }

  internal fun videoAccess(context: Context): NoticeVideoMatch.VideoAccess {
    if (Build.VERSION.SDK_INT >= 33) {
      if (granted(context, Manifest.permission.READ_MEDIA_VIDEO)) return NoticeVideoMatch.VideoAccess.FULL
      if (Build.VERSION.SDK_INT >= 34 && granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
        return NoticeVideoMatch.VideoAccess.PARTIAL
      }
      return NoticeVideoMatch.VideoAccess.NONE
    }
    return if (granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)) {
      NoticeVideoMatch.VideoAccess.FULL
    } else {
      NoticeVideoMatch.VideoAccess.NONE
    }
  }

  private fun granted(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

  private fun preserveNoticeVideo(
    context: Context,
    file: File,
    notice: NoticeVideoMatch.Notice,
  ): PreservedAudio? {
    if (!isVideo(file.name) || !file.isFile || file.length() == 0L) return null
    if (!NoticeVideoMatch.accepts(notice, file.absolutePath)) return null
    val pkg = packageOf(file.absolutePath)
    val origin = originOf(file.absolutePath)
    if (PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length())) {
      return stampNoticeLink(context, findByPath(context, file.absolutePath, file.length()), notice)
    }
    if (PreservedAudioStore.hasSameNameAndSize(context, file.name, file.length(), pkg, origin)) {
      return stampNoticeLink(
        context,
        PreservedAudioStore.findByNameAndSize(context, file.name, file.length(), pkg, origin),
        notice,
      )
    }
    val media = copyToApp(context, file) ?: return null
    return stampNoticeLink(context, media, notice)
  }

  private fun preserveNoticeContent(
    context: Context,
    hit: VideoHit,
    notice: NoticeVideoMatch.Notice,
  ): PreservedAudio? {
    val uri = hit.contentUri ?: return null
    if (!NoticeVideoMatch.accepts(notice, hit.path)) return null
    val stream = runCatching { context.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()
      ?: return null
    val origin = originOf(hit.path)
    val incoming = IncomingAudio(
      uri = uri,
      mimeType = "video/mp4",
      packageName = NoticeVideoMatch.accountOf(notice.packageName),
      receivedAt = notice.receivedAt,
      messageId = notice.id,
      kind = PreservedAudio.KIND_VIDEO,
      origin = origin,
    )
    val written = writeNotificationMedia(context, incoming, hit.displayName, stream)
    return stampNoticeLink(context, written.media?.copy(origin = origin), notice)
  }

  /** O cartão liga o arquivo diretamente pelo id da mensagem e pelo horário do aviso. */
  private fun stampNoticeLink(
    context: Context,
    media: PreservedAudio?,
    notice: NoticeVideoMatch.Notice,
  ): PreservedAudio? {
    if (media == null) return null
    val noticeAt = notice.receivedAt
    val stamped = media.copy(
      originalModifiedAt = if (noticeAt > 0L) noticeAt else media.originalModifiedAt,
      messageId = notice.id.ifBlank { media.messageId },
    )
    val stored = PreservedAudioStore.find(context, stamped.id)
    if (
      stored != null &&
      stored.originalModifiedAt == stamped.originalModifiedAt &&
      stored.origin == stamped.origin &&
      stored.messageId == stamped.messageId
    ) {
      return stored
    }
    val saved = if (stored != null) {
      PreservedAudioStore.update(context, stamped)
    } else if (PreservedAudioStore.save(context, stamped)) {
      stamped
    } else {
      PreservedAudioStore.find(context, stamped.id)
    }
    if (saved != null) {
      OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(saved)
    }
    return saved
  }

  /** Atualiza o messageId de uma mídia já salva do aviso quando o id final do cartão muda. */
  fun updateNotificationMediaMessageId(context: Context, mediaId: String, messageId: String) {
    if (mediaId.isBlank() || messageId.isBlank()) return
    val stored = PreservedAudioStore.find(context, mediaId) ?: return
    if (stored.messageId == messageId) return
    PreservedAudioStore.update(context, stored.copy(messageId = messageId))?.let { updated ->
      OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(updated)
    }
  }

  private fun notifyVideoReady() {
    val now = System.currentTimeMillis()
    if (now - lastVideoNotifyAt < VIDEO_NOTIFY_DEBOUNCE_MS) return
    lastVideoNotifyAt = now
    OtherSideNotificationCaptureModule.getInstance()?.emitWhatsAppVideoReady()
  }

  /**
   * O aviso citou uma nota de voz, foto ou documento que ainda não está no índice.
   * Varre agora e de novo depois que o download teve tempo de fechar o arquivo.
   */
  fun watchForIncomingVoice(context: Context) {
    watchForIncomingMedia(context)
  }

  fun watchForIncomingMedia(context: Context) {
    val appContext = context.applicationContext
    start(appContext)
    scheduler.schedule({ start(appContext) }, QUICK_SETTLE_MS, TimeUnit.MILLISECONDS)
    scheduler.schedule({ start(appContext) }, SETTLE_MS, TimeUnit.MILLISECONDS)
  }

  /**
   * Aviso de foto sem URI ("📷 Enviou uma foto"): espelha documentos — carimba messageId
   * quando o arquivo aparece na pasta / MediaStore dentro da janela.
   */
  fun watchForNoticeImages(context: Context, notices: List<NoticeImageMatch.Notice>) {
    if (notices.isEmpty()) return
    val appContext = context.applicationContext
    rememberNoticeImages(notices)
    scheduleNoticeImageRetries(appContext)
    worker.execute {
      seekNoticeImages(appContext, notices)
      stampPendingImagesFromIndex(appContext)
    }
  }

  private fun rememberNoticeImages(notices: List<NoticeImageMatch.Notice>) {
    synchronized(lock) {
      val oldest = notices.minOf { it.receivedAt } - NoticeImageMatch.LATER_AFTER_MS
      pendingNoticeImages.removeAll { it.receivedAt < oldest }
      for (notice in notices) {
        if (pendingNoticeImages.none { it.id == notice.id }) pendingNoticeImages.add(notice)
      }
    }
  }

  private fun scheduleNoticeImageRetries(context: Context) {
    val appContext = context.applicationContext
    val now = System.currentTimeMillis()
    synchronized(lock) {
      if (imageRetryUntil > now) return
      imageRetryUntil = now + NoticeImageMatch.RETRY_DELAYS_MS.last()
    }
    for (delay in NoticeImageMatch.RETRY_DELAYS_MS) {
      scheduler.schedule({
        queueStoredImageSeek(appContext)
        if (delay == NoticeImageMatch.RETRY_DELAYS_MS.last()) {
          synchronized(lock) { imageRetryUntil = 0L }
        }
      }, delay, TimeUnit.MILLISECONDS)
    }
  }

  private fun seekStoredNoticeImages(context: Context) {
    unlinkInvalidImageLinks(context)
    val now = System.currentTimeMillis()
    val images = PreservedAudioStore.getAll(context).filter { it.kind == PreservedAudio.KIND_IMAGE }
    val notices = OtherSideNotificationStore.getAll(context).mapNotNull { record ->
      if (WhatsAppSystemNotice.isHiddenProgress(record)) return@mapNotNull null
      val imageNotice = isPhotoNotice(record)
      if (!imageNotice) return@mapNotNull null
      val linked = images.any { it.messageId == record.id }
      if (linked) return@mapNotNull null
      // Pendente normal, ou SAVED sem messageId (buraco do Diagnóstico 1.0.30).
      if (!NoticeImageMatch.needsLookup(record.audioStatus, true, record.receivedAt, now) &&
        record.audioStatus != AudioAttachmentDiagnostics.SAVED
      ) {
        return@mapNotNull null
      }
      NoticeImageMatch.Notice(record.packageName, record.receivedAt, record.id)
    }
    if (notices.isEmpty()) return
    rememberNoticeImages(notices)
    seekNoticeImages(context, notices)
    stampPendingImagesFromIndex(context)
  }

  internal fun seekNoticeImages(context: Context, notices: List<NoticeImageMatch.Notice>) {
    unlinkInvalidImageLinks(context)
    if (notices.isEmpty()) return
    // A varredura de pastas / MediaStore (start) já copia; aqui só carimbamos o índice.
    stampPendingImagesFromIndex(context)
    val images = PreservedAudioStore.getAll(context).filter { it.kind == PreservedAudio.KIND_IMAGE }
    for (notice in notices) {
      val linked = images.any { it.messageId == notice.id }
      if (linked) continue
      // Força uma cópia rápida das pastas de imagem próximas ao horário do aviso
      // (também para SAVED sem messageId — Diagnóstico 1.0.30).
      val before = PreservedAudioStore.getAll(context)
      copyRecentImagesNear(context, notice)
      // O índice troca de lista a cada mudança. Sem foto nova, religar tudo de novo daria o mesmo resultado.
      if (PreservedAudioStore.getAll(context) !== before) stampPendingImagesFromIndex(context)
    }
  }

  private fun copyRecentImagesNear(context: Context, notice: NoticeImageMatch.Notice) {
    if (!isSupported() && !canReadMediaImages(context)) return
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return
    val start = notice.receivedAt - NoticeImageMatch.BEFORE_MS
    val end = notice.receivedAt + NoticeImageMatch.LATER_AFTER_MS
    val roots = (CANDIDATE_RELATIVE_ROOTS + accountMediaRelativeRoots(base))
      .filter { it.contains("Images", ignoreCase = true) }
      .distinct()
      .map { File(base, it) }
      .filter { it.isDirectory }
    for (root in roots) {
      runCatching {
        val newest = RecentMediaFiles.newest(
          root = root,
          limit = 80,
          maxVisit = RecentMediaFiles.RECOVERY_MAX_VISIT_PER_ROOT,
        ) { file ->
          file.isFile && isImage(file.name) && file.length() > 0L &&
            accountsCompatible(notice.packageName, path = file.absolutePath)
        }
        for (file in newest.files) {
          val inWindow = fileTimeStamps(file).any { it in start..end } ||
            (file.lastModified() in start..end)
          if (!inWindow) continue
          if (!PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length()) &&
            !PreservedAudioStore.hasSameNameAndSize(
              context,
              file.name,
              file.length(),
              packageOf(file.absolutePath),
              originOf(file.absolutePath),
            )
          ) {
            preserve(context, file)
          }
          stampPendingImageForFile(context, file)
        }
      }
    }
  }

  /** FileObserver / recuperação copiou a foto: carimba o cartão pendente. */
  private fun stampPendingImageForFile(context: Context, file: File) {
    if (!file.isFile || file.length() <= 0L || !isImage(file.name)) return
    val moment = file.lastModified()
    val pending = synchronized(lock) { pendingNoticeImages.toList() }
    val notice = pending
      .filter {
        NoticeImageMatch.acceptsHit(
          hitMoment = moment,
          noticeReceivedAt = it.receivedAt,
          sameAccount = accountsCompatible(it.packageName, path = file.absolutePath),
        ) && imageOriginAllowedForNotice(originOf(file.absolutePath), moment, it.receivedAt)
      }
      .minByOrNull { kotlin.math.abs(it.receivedAt - moment) }
      ?: return
    val pkg = packageOf(file.absolutePath)
    val origin = originOf(file.absolutePath)
    val existing = PreservedAudioStore.findByNameAndSize(context, file.name, file.length(), pkg, origin)
      ?: PreservedAudioStore.getAll(context).firstOrNull { it.sourceKey == sourceKey(file) }
      ?: return
    if (existing.messageId.isNotBlank() && existing.messageId != notice.id) return
    stampImageNoticeSaved(context, notice, existing)
  }

  /**
   * Religa cartões de foto já no índice (cópia sem messageId).
   * Diagnóstico 1.0.30: vários avisos `status=saved` com `linked=-` — o early-exit
   * em SAVED retirava o pendente sem carimbar messageId. Agora só sai se já houver
   * mídia com messageId == notice.id; e não sobrescreve messageId alheio.
   */
  private fun isPhotoNotice(record: CapturedNotification): Boolean {
    if (NotificationVideo.isStickerNotice(record.message)) return false
    return record.attachmentKind == PreservedAudio.KIND_IMAGE ||
      NotificationVideo.isImageNotice(record.message)
  }

  /** Horário real do JPEG. Ignora preservedAt e originalModifiedAt reescrito. */
  internal fun realImageFileTime(media: PreservedAudio): Long {
    if (media.fileModifiedAt > 0L) return media.fileModifiedAt
    val baseKey = media.sourceKey.substringBefore("|link|")
    val path = PartialCopyDedup.sourcePathOf(baseKey)
      ?: baseKey.substringBefore('|').takeIf { it.startsWith("/") }
    val disk = path?.let { File(it) }?.takeIf { it.isFile }?.lastModified() ?: 0L
    if (disk > 0L) return disk
    return media.originalModifiedAt
  }

  private fun imageFileIdentity(media: PreservedAudio): String =
    media.sourceKey.substringBefore("|link|").ifBlank { "${media.fileName}|${media.sizeBytes}" }

  /**
   * Tira vínculo de figurinha, de arquivo fora da janela pelo horário real,
   * e de JPEG repetido em cartão que não é o mais perto.
   */
  internal fun unlinkInvalidImageLinks(context: Context) {
    val notices = OtherSideNotificationStore.getAll(context).associateBy { it.id }
    val images = PreservedAudioStore.getAll(context).filter { it.kind == PreservedAudio.KIND_IMAGE }
    for (media in images) {
      if (media.messageId.isBlank()) continue
      val notice = notices[media.messageId] ?: continue
      val fileAt = realImageFileTime(media)
      val sameAccount = accountsCompatible(
        notice.packageName,
        path = PartialCopyDedup.sourcePathOf(media.sourceKey.substringBefore("|link|")).orEmpty(),
        filePackage = media.sourcePackage,
      )
      val keep = isPhotoNotice(notice) &&
        NoticeImageMatch.decideHit(fileAt, notice.receivedAt, sameAccount).accepts &&
        imageOriginAllowedForNotice(media.origin, fileAt, notice.receivedAt)
      if (!keep) {
        val cleared = media.copy(messageId = "")
        PreservedAudioStore.update(context, cleared)
      }
    }
    val linked = PreservedAudioStore.getAll(context)
      .filter { it.kind == PreservedAudio.KIND_IMAGE && it.messageId.isNotBlank() }
      .groupBy { imageFileIdentity(it) }
    for ((_, rows) in linked) {
      if (rows.size < 2) continue
      val winner = rows.minByOrNull { media ->
        val noticeAt = notices[media.messageId]?.receivedAt ?: Long.MAX_VALUE
        kotlin.math.abs(realImageFileTime(media) - noticeAt)
      } ?: continue
      for (media in rows) {
        if (media.id == winner.id) continue
        PreservedAudioStore.update(context, media.copy(messageId = ""))
      }
    }
  }

  private fun stampPendingImagesFromIndex(context: Context) {
    unlinkInvalidImageLinks(context)
    val pending = synchronized(lock) { pendingNoticeImages.toList() }.filter { notice ->
      val record = OtherSideNotificationStore.getAll(context).firstOrNull { it.id == notice.id }
      record == null || isPhotoNotice(record)
    }.ifEmpty {
      val now = System.currentTimeMillis()
      OtherSideNotificationStore.getAll(context).mapNotNull { record ->
        val imageNotice = isPhotoNotice(record)
        if (!imageNotice) return@mapNotNull null
        val linked = PreservedAudioStore.getAll(context).any {
          it.kind == PreservedAudio.KIND_IMAGE && it.messageId == record.id
        }
        if (linked) return@mapNotNull null
        if (!NoticeImageMatch.needsLookup(record.audioStatus, true, record.receivedAt, now) &&
          record.audioStatus != AudioAttachmentDiagnostics.SAVED
        ) {
          return@mapNotNull null
        }
        // SAVED sem messageId (buraco do 1.0.30) ou ainda pendente: tenta religar.
        NoticeImageMatch.Notice(record.packageName, record.receivedAt, record.id)
      }
    }
    if (pending.isEmpty()) return
    for (notice in pending.sortedBy { it.receivedAt }) {
      val images = PreservedAudioStore.getAll(context).filter { it.kind == PreservedAudio.KIND_IMAGE }
      val alreadyLinked = PreservedAudioStore.getAll(context).any {
        it.kind == PreservedAudio.KIND_IMAGE && it.messageId == notice.id
      }
      if (alreadyLinked) {
        val status = OtherSideNotificationStore.getAll(context)
          .firstOrNull { it.id == notice.id }?.audioStatus
        if (status != AudioAttachmentDiagnostics.SAVED) {
          OtherSideNotificationStore.updateAudioStatus(
            context,
            notice.id,
            AudioAttachmentDiagnostics.SAVED,
          )?.let { OtherSideNotificationCaptureModule.getInstance()?.emitNotification(it) }
        }
        synchronized(lock) { pendingNoticeImages.removeAll { it.id == notice.id } }
        continue
      }
      val taken = images
        .filter { it.messageId.isNotBlank() }
        .map { imageFileIdentity(it) }
        .toSet()
      val match = images
        .filter { !it.sourceKey.contains("|link|") }
        .filter { imageFileIdentity(it) !in taken || it.messageId == notice.id }
        .filter {
          accountsCompatible(
            notice.packageName,
            path = PartialCopyDedup.sourcePathOf(it.sourceKey).orEmpty(),
            filePackage = it.sourcePackage,
          )
        }
        .filter { it.messageId.isBlank() || it.messageId == notice.id }
        .filter {
          val fileAt = realImageFileTime(it)
          fileAt > 0L &&
            NoticeImageMatch.decideHit(fileAt, notice.receivedAt, sameAccount = true).accepts &&
            imageOriginAllowedForNotice(it.origin, fileAt, notice.receivedAt)
        }
        .minByOrNull { media ->
          val ours = if (media.messageId == notice.id) 0 else 1
          val fileAt = realImageFileTime(media)
          ours * 2_000_000_000L + kotlin.math.abs(fileAt - notice.receivedAt)
        }
        ?: continue
      stampImageNoticeSaved(context, notice, match)
    }
  }

  private fun stampImageNoticeSaved(
    context: Context,
    notice: NoticeImageMatch.Notice,
    media: PreservedAudio,
  ) {
    if (media.messageId.isNotBlank() && media.messageId != notice.id) return
    val fileAt = realImageFileTime(media)
    val next = media.copy(
      messageId = notice.id.ifBlank { media.messageId },
      fileModifiedAt = if (media.fileModifiedAt > 0L) media.fileModifiedAt else fileAt,
    )
    val stored = PreservedAudioStore.find(context, next.id)
    if (stored == null ||
      stored.messageId != next.messageId ||
      stored.fileModifiedAt != next.fileModifiedAt
    ) {
      if (stored != null) {
        PreservedAudioStore.update(context, next)
      } else if (PreservedAudioStore.save(context, next)) {
        // novo
      }
      OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(next)
    }
    val stamped = next
    val updated = OtherSideNotificationStore.updateAudioStatus(
      context,
      notice.id,
      AudioAttachmentDiagnostics.SAVED,
    )
    if (updated != null) {
      OtherSideNotificationCaptureModule.getInstance()?.emitNotification(updated)
    }
    synchronized(lock) { pendingNoticeImages.removeAll { it.id == notice.id } }
  }

  /**
   * Copia o áudio ou o vídeo do aviso enquanto o content URI ainda abre. Uma atualização
   * seguinte do WhatsApp troca a linha e o anexo some; a cópia local permanece.
   */
  fun saveNotificationAudio(context: Context, audio: IncomingAudio): PreservedAudio? {
    val opened = openNotification(context, audio.uri) ?: return null
    return writeNotificationAudio(context, audio, opened.displayName, opened.stream)
  }

  /**
   * Copia a imagem do próprio aviso (somente se os bytes forem realmente de imagem)
   * para a foto aparecer no cartão e na aba Fotos — com ou sem MANAGE_EXTERNAL_STORAGE.
   * A pasta do WhatsApp continua como rede de segurança quando o aviso não traz URI.
   */
  fun saveNotificationImage(
    context: Context,
    packageName: String,
    messageId: String,
    notice: ParsedNotice,
  ): PreservedAudio? {
    if (notice.dataUri.isBlank()) return null
    val mime = notice.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    if (!mime.startsWith("image/")) return null
    val opened = openNotification(context, notice.dataUri) ?: return null
    val incoming = IncomingAudio(
      uri = notice.dataUri,
      mimeType = notice.mimeType,
      packageName = packageName,
      receivedAt = notice.receivedAt,
      messageId = messageId,
      kind = PreservedAudio.KIND_IMAGE,
      origin = PreservedAudio.ORIGIN_RECEIVED,
    )
    return writeNotificationMedia(context, incoming, opened.displayName, opened.stream).media
  }

  /**
   * Copia o documento do aviso (PDF etc.) enquanto o content URI ainda abre —
   * o mesmo caminho das fotos. Sem URI, a pasta / MediaStore / busca pelo nome cobrem.
   */
  fun saveNotificationDocument(
    context: Context,
    packageName: String,
    messageId: String,
    notice: ParsedNotice,
  ): PreservedAudio? {
    if (notice.dataUri.isBlank()) return null
    val mime = notice.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
    if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")) return null
    val leaf = leafOf(notice.dataUri)
    val fromMime = mime.startsWith("application/") &&
      !mime.contains("ogg") &&
      !mime.startsWith("application/vnd.android")
    val fromName = isDocument(leaf)
    val fromNotice = NotificationVideo.isDocumentNotice(notice.message)
    if (!fromMime && !fromName && !fromNotice) return null
    val opened = openNotification(context, notice.dataUri) ?: return null
    val preferredName = NoticeDocumentMatch.fileNameFromMessage(notice.message)
      ?: opened.displayName?.takeIf { isDocument(it) }
      ?: leaf.takeIf { isDocument(it) }
    val incoming = IncomingAudio(
      uri = notice.dataUri,
      mimeType = notice.mimeType.ifBlank { "application/octet-stream" },
      packageName = packageName,
      receivedAt = notice.receivedAt,
      messageId = messageId,
      kind = PreservedAudio.KIND_DOCUMENT,
      origin = PreservedAudio.ORIGIN_RECEIVED,
    )
    return writeNotificationMedia(context, incoming, preferredName, opened.stream).media
  }

  /**
   * O aviso citou um PDF pelo nome e o arquivo ainda não está no índice.
   * Procura nas pastas / Download / MediaStore e tenta de novo enquanto a janela abre.
   */
  fun watchForNoticeDocuments(context: Context, notices: List<NoticeDocumentMatch.Notice>) {
    if (notices.isEmpty()) return
    val appContext = context.applicationContext
    rememberNoticeDocuments(notices)
    scheduleNoticeDocumentRetries(appContext)
    documentWorker.execute { seekNoticeDocuments(appContext, notices) }
  }

  private fun rememberNoticeDocuments(notices: List<NoticeDocumentMatch.Notice>) {
    synchronized(lock) {
      val oldest = notices.minOf { it.receivedAt } - NoticeDocumentMatch.LATER_AFTER_MS
      pendingNoticeDocuments.removeAll { it.receivedAt < oldest }
      for (notice in notices) {
        if (pendingNoticeDocuments.none { it.id == notice.id }) pendingNoticeDocuments.add(notice)
      }
    }
  }

  private fun scheduleNoticeDocumentRetries(context: Context) {
    val appContext = context.applicationContext
    val now = System.currentTimeMillis()
    synchronized(lock) {
      if (documentRetryUntil > now) return
      documentRetryUntil = now + NoticeDocumentMatch.RETRY_DELAYS_MS.last()
    }
    for (delay in NoticeDocumentMatch.RETRY_DELAYS_MS) {
      scheduler.schedule({
        queueStoredDocumentSeek(appContext)
        if (delay == NoticeDocumentMatch.RETRY_DELAYS_MS.last()) {
          synchronized(lock) { documentRetryUntil = 0L }
        }
      }, delay, TimeUnit.MILLISECONDS)
    }
  }

  private fun seekStoredNoticeDocuments(context: Context) {
    val now = System.currentTimeMillis()
    val notices = OtherSideNotificationStore.getAll(context).mapNotNull { record ->
      if (WhatsAppSystemNotice.isHiddenProgress(record)) return@mapNotNull null
      val documentNotice = record.attachmentKind == PreservedAudio.KIND_DOCUMENT ||
        NotificationVideo.isDocumentNotice(record.message)
      if (!NoticeDocumentMatch.needsLookup(record.audioStatus, documentNotice, record.receivedAt, now)) {
        return@mapNotNull null
      }
      val fileName = NoticeDocumentMatch.fileNameFromMessage(record.message) ?: return@mapNotNull null
      NoticeDocumentMatch.Notice(record.packageName, record.receivedAt, record.id, fileName)
    }
    if (notices.isEmpty()) return
    rememberNoticeDocuments(notices)
    seekNoticeDocuments(context, notices)
  }

  internal fun seekNoticeDocuments(context: Context, notices: List<NoticeDocumentMatch.Notice>) {
    if (notices.isEmpty()) return
    val pending = notices.toMutableList()
    val hits = documentFilesMatching(context, notices)
    for (notice in notices) {
      val linked = linkDocumentNotice(context, notice, preloadedHits = hits)
      if (linked) pending.removeAll { it.id == notice.id }
    }
    val now = System.currentTimeMillis()
    for (notice in pending) {
      val next = NoticeDocumentMatch.reason(
        canSearch = isSupported() || canReadDocuments(context),
        folderReadable = documentFoldersReadable(),
        now = now,
        receivedAt = notice.receivedAt,
      )
      if (!NoticeDocumentMatch.replaceStatus(
          OtherSideNotificationStore.getAll(context).firstOrNull { it.id == notice.id }?.audioStatus.orEmpty(),
          next,
        )
      ) {
        continue
      }
      val updated = OtherSideNotificationStore.updateAudioStatus(context, notice.id, next)
      if (updated != null) {
        OtherSideNotificationCaptureModule.getInstance()?.emitNotification(updated)
      }
    }
  }

  /**
   * Caminho único de ligação: a mesma decisão do Diagnóstico (`decideHit`) +
   * preservação que reutiliza índice já existente (mesmo sob pacote pessoal /
   * accounts/) e permite vários cartões no mesmo ficheiro reenviado.
   */
  internal fun linkDocumentNotice(context: Context, notice: NoticeDocumentMatch.Notice): Boolean =
    linkDocumentNotice(context, notice, preloadedHits = null)

  private fun linkDocumentNotice(
    context: Context,
    notice: NoticeDocumentMatch.Notice,
    preloadedHits: List<DocumentHit>?,
  ): Boolean {
    if (PreservedAudioStore.getAll(context).any {
        it.kind == PreservedAudio.KIND_DOCUMENT && it.messageId == notice.id
      }
    ) {
      OtherSideNotificationStore.updateAudioStatus(
        context,
        notice.id,
        AudioAttachmentDiagnostics.SAVED,
      )?.let { OtherSideNotificationCaptureModule.getInstance()?.emitNotification(it) }
      synchronized(lock) { pendingNoticeDocuments.removeAll { it.id == notice.id } }
      return true
    }
    val diskHits = preloadedHits ?: documentFilesMatching(context, listOf(notice))
    val match = diskHits
      .map { hit ->
        val decision = NoticeDocumentMatch.decideHit(
          noticeFileName = notice.fileName,
          hitName = hit.name,
          hitMoment = hit.moment,
          noticeReceivedAt = notice.receivedAt,
          sameAccount = accountMatchesPath(notice.packageName, hit),
        )
        Triple(hit, decision, if (NoticeDocumentMatch.namesMatch(hit.name, notice.fileName)) 0 else 1)
      }
      .filter { it.second.accepts }
      .minByOrNull { (hit, _, exact) ->
        exact * 1_000_000_000L + kotlin.math.abs(hit.moment - notice.receivedAt)
      }
      ?.first
    if (match != null) {
      val saved = preserveDocumentHit(context, match, notice)
      if (saved != null) {
        stampDocumentNoticeSaved(context, notice, saved)
        return true
      }
    }
    // Índice já tem o PDF (cópia anterior / outro cartão): religa sem novo download.
    val fromIndex = findReusablePreservedDocument(context, notice, match?.name, match?.size ?: -1L)
    if (fromIndex != null) {
      val shared = shareDocumentWithNotice(context, fromIndex, notice) ?: return false
      stampDocumentNoticeSaved(context, notice, shared)
      return true
    }
    return false
  }

  private fun documentFoldersReadable(): Boolean {
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return false
    return (DOCUMENT_RELATIVE_ROOTS + accountMediaRelativeRoots(base).filter {
      it.contains("Documents", ignoreCase = true)
    }).any { File(base, it).isDirectory }
  }

  private data class DocumentHit(val file: File?, val contentUri: String?, val name: String, val size: Long, val moment: Long)

  private fun documentFilesMatching(
    context: Context,
    notices: List<NoticeDocumentMatch.Notice>,
  ): List<DocumentHit> {
    if (notices.isEmpty()) return emptyList()
    val hits = ArrayList<DocumentHit>()
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory()
    if (base != null) {
      val roots = (
        DOCUMENT_RELATIVE_ROOTS +
          DOWNLOAD_DOCUMENT_RELATIVE_ROOTS +
          accountMediaRelativeRoots(base).filter { it.contains("Documents", ignoreCase = true) }
        )
        .distinct()
        .map { File(base, it) }
        .filter { it.isDirectory }
      for (root in roots) {
        runCatching {
          // Bounded: Documents costuma ser pequeno, mas accounts/{id}/Media pode crescer.
          val newest = RecentMediaFiles.newest(
            root = root,
            limit = 400,
            maxVisit = RecentMediaFiles.DEFAULT_MAX_VISIT,
          ) { it.isFile && isDocument(it.name) && it.length() > 0L }
          for (file in newest.files) {
            val moment = recoveryStamp(file)
            // Inclui nome igual mesmo com conta divergente: o seek ainda exige
            // acceptsHit; o diagnóstico passa a mostrar account_mismatch em vez de no_hits.
            val useful = notices.any { notice ->
              NoticeDocumentMatch.namesMatch(notice.fileName, file.name) ||
                NoticeDocumentMatch.stemsLooselyMatch(notice.fileName, file.name) ||
                NoticeDocumentMatch.acceptsHit(
                  noticeFileName = notice.fileName,
                  hitName = file.name,
                  hitMoment = moment,
                  noticeReceivedAt = notice.receivedAt,
                  sameAccount = accountMatchesPath(notice.packageName, file.absolutePath),
                )
            }
            if (!useful) continue
            hits.add(
              DocumentHit(
                file = file,
                contentUri = null,
                name = file.name,
                size = file.length(),
                moment = moment,
              ),
            )
          }
        }
      }
    }
    hits.addAll(documentHitsFromMediaStore(context, notices))
    return hits
  }

  private fun accountMatchesPath(packageName: String, hit: DocumentHit): Boolean {
    val path = hit.file?.absolutePath ?: ""
    return accountsCompatible(packageName, path = path)
  }

  private fun accountMatchesPath(packageName: String, path: String): Boolean =
    accountsCompatible(packageName, path = path)

  /**
   * Conta do aviso compatível com o caminho/pacote do arquivo.
   *
   * Diagnóstico 1.0.31 (17:48): avisos `com.whatsapp.w4b` (FR 0223) citavam
   * `documento-2.pdf` / "Enviou uma foto", mas os arquivos estavam só em
   * `Android/media/com.whatsapp/WhatsApp/accounts/1001/...` — as pastas Media
   * do Business estavam vazias/ausentes. `packageOf` marca esse caminho como
   * pessoal; a comparação estrita rejeitava o hit (`seek=no_hits` / foto
   * `accepts=false` só com imagens w4b antigas).
   */
  internal fun accountsCompatible(
    noticePackage: String,
    path: String = "",
    filePackage: String = "",
  ): Boolean {
    val noticeAccount = NoticeDocumentMatch.accountOf(noticePackage)
    val normalized = path.replace('\\', '/').lowercase(Locale.ROOT)
    if (normalized.contains("/download")) return true
    // Pacote declarado no índice (ex.: cópia w4b gravada em Pictures/) prevalece.
    if (filePackage.isNotEmpty() &&
      NoticeDocumentMatch.accountOf(filePackage) == noticeAccount
    ) {
      return true
    }
    if (path.isEmpty()) {
      return filePackage.isEmpty()
    }
    val pathAccount = NoticeDocumentMatch.accountOf(packageOf(path))
    if (pathAccount == noticeAccount) return true
    // Business ↔ multi-conta do pacote pessoal (accounts/{id}), não o Media principal.
    return noticeAccount == "com.whatsapp.w4b" &&
      pathAccount == "com.whatsapp" &&
      isPersonalMultiAccountPath(path)
  }

  /** Pasta `.../com.whatsapp/WhatsApp/accounts/{id}/...` (não o Media principal). */
  internal fun isPersonalMultiAccountPath(path: String): Boolean {
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    return lower.contains("/com.whatsapp/whatsapp/accounts/")
  }

  /**
   * Fotos em Sent/ só ligam se o mtime está na janela curta do aviso.
   * Diagnóstico 1748: IMG-20261130-WA0100.jpg em accounts/1001/.../Sent no
   * mesmo segundo do aviso w4b — o filtro cego `origin != SENT` descartava.
   */
  internal fun imageOriginAllowedForNotice(
    origin: String,
    hitMoment: Long,
    noticeReceivedAt: Long,
  ): Boolean {
    if (origin != PreservedAudio.ORIGIN_SENT) return true
    return kotlin.math.abs(hitMoment - noticeReceivedAt) <= NoticeImageMatch.BEFORE_MS
  }

  private fun documentHitsFromMediaStore(
    context: Context,
    notices: List<NoticeDocumentMatch.Notice>,
  ): List<DocumentHit> {
    if (notices.isEmpty()) return emptyList()
    if (!canReadDocuments(context) && !isSupported()) return emptyList()
    val collections = ArrayList<Uri>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      collections.add(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL))
      runCatching { collections.add(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL)) }
    } else {
      collections.add(MediaStore.Files.getContentUri("external"))
    }
    val out = ArrayList<DocumentHit>()
    // Busca pelo nome citado (e variantes "nome (1).ext"): não depende do teto de 400 linhas.
    for (notice in notices) {
      // stripInvisible + page suffix: reforça se o Notice veio com nome poluído.
      val exact = NoticeDocumentMatch.cleanFileName(notice.fileName)
      if (exact.isEmpty()) continue
      val stem = exact.substringBeforeLast('.', exact)
      val ext = NoticeDocumentMatch.extensionOf(exact)
      val names = linkedSetOf(exact)
      if (ext.isNotEmpty()) {
        names.add("$stem (1).$ext")
        names.add("$stem (2).$ext")
      }
      for (name in names) {
        // Busca pelo nome exato: não exige path WhatsApp (DATA/RELATIVE_PATH vazios em
        // storage com escopo rejeitavam o PDF mesmo com DISPLAY_NAME certo).
        out.addAll(
          queryDocumentMediaStoreByName(context, collections, name, requireKnownPath = false),
        )
      }
    }
    // Complemento: janela recente limitada (não esconde o PDF que acabou de abrir se o nome bater acima).
    out.addAll(queryRecentDocumentMediaStore(context, collections, notices))
    return out
  }

  private fun queryDocumentMediaStoreByName(
    context: Context,
    collections: List<Uri>,
    displayName: String,
    requireKnownPath: Boolean = true,
  ): List<DocumentHit> {
    val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
    val args = arrayOf(displayName)
    return scanDocumentMediaStoreRows(
      context,
      collections,
      selection,
      args,
      maxRows = 20,
      requireKnownPath = requireKnownPath,
    )
  }

  private fun queryRecentDocumentMediaStore(
    context: Context,
    collections: List<Uri>,
    notices: List<NoticeDocumentMatch.Notice>,
  ): List<DocumentHit> {
    val cutoffSec = (System.currentTimeMillis() - NoticeDocumentMatch.LATER_AFTER_MS) / 1000L
    val selection =
      "(${MediaStore.MediaColumns.DATE_ADDED} >= ? OR ${MediaStore.MediaColumns.DATE_MODIFIED} >= ?)"
    val args = arrayOf(cutoffSec.toString(), cutoffSec.toString())
    val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"
    val rows = scanDocumentMediaStoreRows(
      context,
      collections,
      selection,
      args,
      maxRows = 400,
      sort = sort,
      requireKnownPath = true,
    )
    return rows.filter { hit ->
      notices.any { notice ->
        NoticeDocumentMatch.acceptsHit(
          noticeFileName = notice.fileName,
          hitName = hit.name,
          hitMoment = hit.moment,
          noticeReceivedAt = notice.receivedAt,
          sameAccount = accountMatchesPath(notice.packageName, hit),
        )
      }
    }
  }

  private fun scanDocumentMediaStoreRows(
    context: Context,
    collections: List<Uri>,
    selection: String,
    args: Array<String>,
    maxRows: Int,
    sort: String? = null,
    requireKnownPath: Boolean = true,
  ): List<DocumentHit> {
    val out = ArrayList<DocumentHit>()
    for (collection in collections.distinct()) {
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
      val cursor = runCatching {
        context.contentResolver.query(collection, projection.toTypedArray(), selection, args, sort)
      }.getOrNull() ?: continue
      var scanned = 0
      cursor.use { rows ->
        val idCol = rows.getColumnIndex(MediaStore.MediaColumns._ID)
        val nameCol = rows.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val sizeCol = rows.getColumnIndex(MediaStore.MediaColumns.SIZE)
        val modifiedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
        val addedCol = rows.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
        val dataCol = rows.getColumnIndex(MediaStore.MediaColumns.DATA)
        val relativeCol = rows.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        if (idCol < 0 || nameCol < 0) return@use
        while (rows.moveToNext() && scanned < maxRows) {
          scanned += 1
          val name = rows.getString(nameCol)?.trim().orEmpty()
          if (!isDocument(name)) continue
          val size = if (sizeCol >= 0) rows.getLong(sizeCol) else 0L
          if (size <= 0L) continue
          val data = if (dataCol >= 0) rows.getString(dataCol).orEmpty() else ""
          val relative = if (relativeCol >= 0) rows.getString(relativeCol).orEmpty() else ""
          val path = data.ifBlank {
            if (relative.isNotBlank()) relative.trimEnd('/', '\\') + "/" + name else ""
          }
          // Nome exato (requireKnownPath=false): aceita path vazio / sem "whatsapp".
          if (requireKnownPath && path.isNotBlank() && !isDocumentMediaStorePath(path)) continue
          if (requireKnownPath && path.isBlank()) continue
          val modifiedAt = if (modifiedCol >= 0) rows.getLong(modifiedCol) * 1000L else 0L
          val addedAt = if (addedCol >= 0) rows.getLong(addedCol) * 1000L else 0L
          val uri = ContentUris.withAppendedId(collection, rows.getLong(idCol)).toString()
          out.add(
            DocumentHit(
              file = data.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.isFile },
              contentUri = uri,
              name = name,
              size = size,
              moment = maxOf(modifiedAt, addedAt),
            ),
          )
        }
      }
    }
    return out
  }

  /** FileObserver copiou o PDF: carimba o cartão pendente sem o dono reabrir o app. */
  private fun stampPendingDocumentForFile(context: Context, file: File) {
    if (!file.isFile || file.length() <= 0L) return
    val moment = recoveryStamp(file)
    val pending = synchronized(lock) { pendingNoticeDocuments.toList() }
    val notice = pending.firstOrNull { candidate ->
      NoticeDocumentMatch.decideHit(
        noticeFileName = candidate.fileName,
        hitName = file.name,
        hitMoment = moment,
        noticeReceivedAt = candidate.receivedAt,
        sameAccount = accountMatchesPath(candidate.packageName, file.absolutePath),
      ).accepts
    } ?: return
    val hit = DocumentHit(
      file = file,
      contentUri = null,
      name = file.name,
      size = file.length(),
      moment = moment,
    )
    val saved = preserveDocumentHit(context, hit, notice) ?: return
    stampDocumentNoticeSaved(context, notice, saved)
  }

  private fun preserveDocumentHit(
    context: Context,
    hit: DocumentHit,
    notice: NoticeDocumentMatch.Notice,
  ): PreservedAudio? {
    // Diagnóstico 1902: índice tinha (ou viria a ter) o PDF como com.whatsapp
    // (accounts/1001), enquanto o aviso é w4b — findByNameAndSize(w4b) falhava,
    // copyToApp gerava o mesmo sourceKey e save() descartava → accepts=true sem link.
    findReusablePreservedDocument(context, notice, hit.name, hit.size)?.let { existing ->
      return shareDocumentWithNotice(context, existing, notice)
    }
    hit.file?.let { file ->
      if (file.isFile && file.length() > 0L) {
        val byPath = PreservedAudioStore.getAll(context).firstOrNull {
          it.kind == PreservedAudio.KIND_DOCUMENT &&
            sameSourceFile(it.sourceKey, file.absolutePath, file.length())
        }
        if (byPath != null) return shareDocumentWithNotice(context, byPath, notice)
        val copied = copyToApp(context, file) ?: return@let
        val withMsg = copied.copy(messageId = notice.id)
        if (PreservedAudioStore.save(context, withMsg)) {
          OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(withMsg)
          return withMsg
        }
        val raced = PreservedAudioStore.getAll(context).firstOrNull {
          sameSourceFile(it.sourceKey, file.absolutePath, file.length())
        }
        if (raced != null) return shareDocumentWithNotice(context, raced, notice)
      }
    }
    val uri = hit.contentUri ?: return null
    val stream = runCatching { context.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull()
      ?: return null
    val incoming = IncomingAudio(
      uri = uri,
      mimeType = "application/octet-stream",
      packageName = NoticeDocumentMatch.accountOf(notice.packageName),
      receivedAt = notice.receivedAt,
      messageId = notice.id,
      kind = PreservedAudio.KIND_DOCUMENT,
      origin = PreservedAudio.ORIGIN_RECEIVED,
    )
    return writeNotificationMedia(context, incoming, hit.name, stream).media
  }

  /**
   * PDF já no índice (qualquer pacote compatível). Inclui o caso accounts/1001
   * marcado como com.whatsapp para aviso w4b.
   */
  private fun findReusablePreservedDocument(
    context: Context,
    notice: NoticeDocumentMatch.Notice,
    hitName: String?,
    hitSize: Long,
  ): PreservedAudio? {
    val wantName = hitName?.takeIf { it.isNotEmpty() } ?: notice.fileName
    if (wantName.isEmpty()) return null
    return PreservedAudioStore.getAll(context)
      .asSequence()
      .filter { it.kind == PreservedAudio.KIND_DOCUMENT }
      .filter {
        NoticeDocumentMatch.namesMatch(it.fileName, wantName) ||
          NoticeDocumentMatch.stemsLooselyMatch(it.fileName, wantName)
      }
      .filter { hitSize <= 0L || it.sizeBytes == hitSize }
      .filter {
        accountsCompatible(
          notice.packageName,
          path = PartialCopyDedup.sourcePathOf(it.sourceKey).orEmpty(),
          filePackage = it.sourcePackage,
        )
      }
      .minByOrNull { media ->
        val already = if (media.messageId == notice.id) 0 else 1
        val named = if (NoticeDocumentMatch.namesMatch(media.fileName, wantName)) 0 else 1
        already * 2_000_000_000L + named * 1_000_000_000L +
          kotlin.math.abs(media.originalModifiedAt - notice.receivedAt)
      }
  }

  /**
   * Um ficheiro → vários cartões (reenvio do mesmo PDF). Não rouba o messageId
   * do cartão anterior: clona a linha do índice apontando para o mesmo localPath.
   */
  private fun shareDocumentWithNotice(
    context: Context,
    existing: PreservedAudio,
    notice: NoticeDocumentMatch.Notice,
  ): PreservedAudio? {
    if (existing.messageId.isEmpty() || existing.messageId == notice.id) {
      val updated = existing.copy(messageId = notice.id)
      if (existing.messageId != notice.id) {
        PreservedAudioStore.update(context, updated)
          ?: run {
            if (!PreservedAudioStore.save(context, updated)) return null
          }
      }
      return updated
    }
    val shared = existing.copy(
      id = hash("${existing.id}|link|${notice.id}"),
      sourceKey = "${existing.sourceKey}|link|${notice.id}",
      messageId = notice.id,
      preservedAt = System.currentTimeMillis(),
    )
    if (!PreservedAudioStore.save(context, shared)) {
      return PreservedAudioStore.getAll(context).firstOrNull { it.messageId == notice.id }
    }
    OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(shared)
    return shared
  }

  private fun stampDocumentNoticeSaved(
    context: Context,
    notice: NoticeDocumentMatch.Notice,
    media: PreservedAudio,
  ) {
    if (media.messageId.isEmpty()) {
      updateNotificationMediaMessageId(context, media.id, notice.id)
    } else if (media.messageId != notice.id) {
      // Defesa: nunca sobrescrever messageId de outro cartão — partilha.
      shareDocumentWithNotice(context, media, notice) ?: return
    }
    val updated = OtherSideNotificationStore.updateAudioStatus(
      context,
      notice.id,
      AudioAttachmentDiagnostics.SAVED,
    )
    if (updated != null) {
      OtherSideNotificationCaptureModule.getInstance()?.emitNotification(updated)
    }
    synchronized(lock) { pendingNoticeDocuments.removeAll { it.id == notice.id } }
  }

  /**
   * Abre cada URI do aviso. Tipo de imagem ou URI sem extensão não descarta o arquivo:
   * JPEG fica de fora, e bytes de vídeo (ftyp ou WebM) são gravados.
   */
  fun saveNotificationVideos(
    context: Context,
    packageName: String,
    messageId: String,
    notice: ParsedNotice,
  ): VideoSave {
    if (!VIDEO_CAPTURE_ENABLED) return VideoSave.None
    val uris = buildList {
      if (notice.dataUri.isNotBlank()) add(notice.dataUri to notice.mimeType)
      addAll(notice.extraVideoUris)
    }.distinctBy { it.first }
    if (uris.isEmpty()) return VideoSave.None
    var saved: PreservedAudio? = null
    var declaredUnreadable = false
    var unreadable = false
    var noBytes = false
    var notVideo = false
    for ((uri, mime) in uris) {
      val normalized = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
      val declared = normalized.startsWith("video/") || isVideo(leafOf(uri))
      val incoming = IncomingAudio(
        uri = uri,
        mimeType = mime,
        packageName = packageName,
        receivedAt = notice.receivedAt,
        messageId = messageId,
        kind = PreservedAudio.KIND_VIDEO,
      )
      val opened = openNotification(context, uri)
      if (opened == null) {
        if (declared) declaredUnreadable = true else unreadable = true
        continue
      }
      val written = writeNotificationMedia(context, incoming, opened.displayName, opened.stream)
      when {
        written.media != null -> saved = written.media
        written.notVideo -> notVideo = true
        written.empty -> noBytes = true
        else -> if (declared) declaredUnreadable = true else unreadable = true
      }
    }
    if (saved != null) return VideoSave.Saved(saved)
    if (declaredUnreadable) return VideoSave.Unreadable
    if (noBytes) return VideoSave.NoBytes
    if (notVideo) return VideoSave.NotVideo
    if (unreadable) return VideoSave.Unreadable
    return VideoSave.None
  }

  internal fun writeNotificationAudio(
    context: Context,
    audio: IncomingAudio,
    displayName: String?,
    input: InputStream,
  ): PreservedAudio? = writeNotificationMedia(context, audio, displayName, input).media

  internal fun writeNotificationMedia(
    context: Context,
    audio: IncomingAudio,
    displayName: String?,
    input: InputStream,
  ): MediaWrite {
    return try {
      input.use { stream ->
        val video = audio.kind == PreservedAudio.KIND_VIDEO
        val image = audio.kind == PreservedAudio.KIND_IMAGE
        val document = audio.kind == PreservedAudio.KIND_DOCUMENT
        val head = readPrefix(stream, 16)
        if (video) {
          val mime = audio.mimeType.substringBefore(';').trim().lowercase(Locale.ROOT)
          val declared = mime.startsWith("video/") || isVideo(displayName.orEmpty()) || isVideo(leafOf(audio.uri))
          if (head.size < 8) return MediaWrite(empty = true)
          if (NotificationVideo.imageBytes(head)) return MediaWrite(notVideo = true)
          if (!declared && !NotificationVideo.videoBytes(head)) return MediaWrite(notVideo = true)
        } else if (image) {
          if (head.size < 4) return MediaWrite(empty = true)
          if (!NotificationVideo.imageBytes(head)) return MediaWrite(notVideo = true)
        }
        val identity = when {
          video -> NotificationVideo.identity(audio)
          image -> "notification-image://${audio.packageName}/${audio.messageId.ifBlank { NotificationVideo.uriKey(audio.uri) }}/${NotificationVideo.uriKey(audio.uri)}"
          document -> "notification-document://${audio.packageName}/${audio.messageId.ifBlank { NotificationVideo.uriKey(audio.uri) }}/${NotificationVideo.uriKey(audio.uri)}"
          else -> NotificationAudio.identity(audio)
        }
        val destDir = File(context.filesDir, DEST_DIR).apply { mkdirs() }
        val tempTag = audio.messageId.ifBlank { NotificationVideo.uriKey(audio.uri) }.take(24)
        val temp = File(destDir, "notice-$tempTag.part")
        temp.outputStream().use { output ->
          if (head.isNotEmpty()) output.write(head)
          stream.copyTo(output)
        }
        val size = temp.length()
        if (size <= 0L) {
          temp.delete()
          return MediaWrite(empty = true)
        }
        findSaved(context, identity, size)?.let { existing ->
          temp.delete()
          return MediaWrite(media = existing)
        }
        val fileName = when {
          video -> NotificationVideo.fileNameFor(displayName, audio.uri, audio.mimeType, audio.receivedAt)
          image -> imageFileNameFor(displayName, audio.uri, audio.mimeType, audio.receivedAt)
          document -> documentFileNameFor(displayName, audio.uri, audio.mimeType, audio.receivedAt)
          else -> NotificationAudio.fileNameFor(displayName, audio.uri, audio.mimeType, audio.receivedAt)
        }
        if (PreservedAudioStore.hasSameNameAndSize(context, fileName, size, audio.packageName, audio.origin)) {
          temp.delete()
          return MediaWrite(
            media = PreservedAudioStore.findByNameAndSize(context, fileName, size, audio.packageName, audio.origin),
          )
        }
        val sourceKey = "$identity|$size"
        val id = hash(sourceKey)
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val dest = File(destDir, if (extension.isEmpty()) id else "$id.$extension")
        if (!temp.renameTo(dest)) {
          temp.copyTo(dest, overwrite = true)
          temp.delete()
        }
        if (!dest.isFile || dest.length() != size) {
          dest.delete()
          return MediaWrite(empty = true)
        }
        val thumbPath = when {
          image -> writeThumbnail(context, dest, id).orEmpty()
          video -> writeVideoThumbnail(context, dest, id).orEmpty()
          else -> ""
        }
        val media = PreservedAudio(
          id = id,
          sourceKey = sourceKey,
          fileName = fileName,
          localPath = dest.absolutePath,
          sizeBytes = dest.length(),
          sourcePackage = audio.packageName,
          origin = audio.origin,
          originalModifiedAt = audio.receivedAt,
          preservedAt = System.currentTimeMillis(),
          kind = audio.kind,
          thumbPath = thumbPath,
          messageId = audio.messageId,
        )
        if (!PreservedAudioStore.save(context, media)) {
          val kept = PreservedAudioStore.find(context, id)
          if (kept == null) dest.delete()
          return MediaWrite(media = kept)
        }
        OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(media)
        MediaWrite(media = media)
      }
    } catch (error: Exception) {
      Log.e(TAG, "Não foi possível copiar a mídia do aviso", error)
      MediaWrite()
    }
  }

  private fun imageFileNameFor(displayName: String?, uri: String, mime: String, receivedAt: Long): String {
    val cleanDisplay = displayName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
    if (cleanDisplay.isNotEmpty() && cleanDisplay.length <= 180 && !cleanDisplay.contains("..") && isImage(cleanDisplay)) {
      return cleanDisplay
    }
    val cleanLeaf = leafOf(uri).trim()
    if (cleanLeaf.isNotEmpty() && cleanLeaf.length <= 180 && !cleanLeaf.contains("..") && isImage(cleanLeaf)) {
      return cleanLeaf
    }
    val ext = when (mime.substringBefore(';').trim().lowercase(Locale.ROOT)) {
      "image/png" -> "png"
      "image/webp" -> "webp"
      "image/gif" -> "gif"
      else -> "jpg"
    }
    return "foto-$receivedAt-${NotificationVideo.uriKey(uri)}.$ext"
  }

  private fun documentFileNameFor(displayName: String?, uri: String, mime: String, receivedAt: Long): String {
    val cleanDisplay = displayName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
    if (cleanDisplay.isNotEmpty() && cleanDisplay.length <= 180 && !cleanDisplay.contains("..") && isDocument(cleanDisplay)) {
      return cleanDisplay
    }
    val cleanLeaf = leafOf(uri).trim()
    if (cleanLeaf.isNotEmpty() && cleanLeaf.length <= 180 && !cleanLeaf.contains("..") && isDocument(cleanLeaf)) {
      return cleanLeaf
    }
    val ext = when (mime.substringBefore(';').trim().lowercase(Locale.ROOT)) {
      "application/pdf" -> "pdf"
      "application/msword" -> "doc"
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
      "application/vnd.ms-excel" -> "xls"
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
      else -> cleanDisplay.substringAfterLast('.', "pdf").ifBlank { "pdf" }
    }
    return "doc-$receivedAt-${NotificationVideo.uriKey(uri)}.$ext"
  }

  private fun readPrefix(stream: InputStream, size: Int): ByteArray {
    val buffer = ByteArray(size)
    var offset = 0
    while (offset < size) {
      val read = stream.read(buffer, offset, size - offset)
      if (read < 0) break
      offset += read
    }
    return if (offset == buffer.size) buffer else buffer.copyOf(offset)
  }

  private fun leafOf(uri: String): String =
    uri.substringBefore('?').substringAfterLast('/').substringAfterLast(':')

  private data class Opened(val stream: InputStream, val displayName: String?)

  /**
   * openInputStream falha em alguns provedores de vídeo. O descritor aberto aqui continua
   * legível mesmo se o WhatsApp revogar o URI numa atualização seguinte do aviso.
   */
  private fun openNotification(context: Context, rawUri: String): Opened? {
    val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return null
    if (uri == Uri.EMPTY) return null
    val displayName = queryDisplayName(context, uri)
    try {
      context.contentResolver.openInputStream(uri)?.let { return Opened(it, displayName) }
    } catch (_: Exception) {
      // tenta o descritor de arquivo abaixo
    }
    val client = try {
      context.contentResolver.acquireUnstableContentProviderClient(uri)
    } catch (_: Exception) {
      null
    } ?: return null
    return try {
      val descriptor = client.openFile(uri, "r")
      if (descriptor == null) {
        client.close()
        null
      } else {
        Opened(DescriptorStream(descriptor, client), displayName)
      }
    } catch (_: Exception) {
      try {
        client.close()
      } catch (_: Exception) {
        // o cliente já fechou
      }
      null
    }
  }

  private class DescriptorStream(
    private val descriptor: android.os.ParcelFileDescriptor,
    private val client: android.content.ContentProviderClient,
  ) : FileInputStream(descriptor.fileDescriptor) {
    override fun close() {
      try {
        super.close()
      } finally {
        try {
          descriptor.close()
        } catch (_: Exception) {
          // já fechado
        }
        try {
          client.close()
        } catch (_: Exception) {
          // já fechado
        }
      }
    }
  }

  private fun preserve(context: Context, file: File) {
    if (!isMedia(file.name) || !file.isFile || file.length() == 0L) return
    val pkg = packageOf(file.absolutePath)
    val origin = originOf(file.absolutePath)
    if (PreservedAudioStore.hasSameFile(context, file.absolutePath, file.length())) return
    if (PreservedAudioStore.hasSameNameAndSize(context, file.name, file.length(), pkg, origin)) return
    val media = copyToApp(context, file) ?: return
    if (PreservedAudioStore.save(context, media)) {
      OtherSideNotificationCaptureModule.getInstance()?.emitAudioPreserved(media)
    }
  }

  /** Copia o arquivo para o armazenamento do app, sem mexer no índice. */
  private fun copyToApp(context: Context, file: File): PreservedAudio? {
    try {
      val sizeBefore = file.length()
      val sourceKey = sourceKey(file)

      val destDir = File(context.filesDir, DEST_DIR).apply { mkdirs() }
      val id = hash(sourceKey)
      val extension = file.extension.lowercase(Locale.ROOT)
      val dest = File(destDir, if (extension.isEmpty()) id else "$id.$extension")
      file.inputStream().use { input -> dest.outputStream().use(input::copyTo) }
      if (file.length() != sizeBefore || dest.length() != sizeBefore) {
        // O WhatsApp ainda estava gravando: a cópia ficaria cortada. O próximo evento copia de novo.
        dest.delete()
        return null
      }

      val kind = kindOf(file.name)
      val thumbPath = when (kind) {
        PreservedAudio.KIND_IMAGE -> writeThumbnail(context, dest, id).orEmpty()
        PreservedAudio.KIND_VIDEO -> writeVideoThumbnail(context, dest, id).orEmpty()
        else -> ""
      }
      // Documento: mtime do boleto é antigo; recoveryStamp (creationTime) é a chegada.
      val arrived = if (kind == PreservedAudio.KIND_DOCUMENT) recoveryStamp(file) else file.lastModified()

      return PreservedAudio(
        id = id,
        sourceKey = sourceKey,
        fileName = file.name,
        localPath = dest.absolutePath,
        sizeBytes = dest.length(),
        sourcePackage = packageOf(file.absolutePath),
        origin = originOf(file.absolutePath),
        originalModifiedAt = arrived,
        preservedAt = System.currentTimeMillis(),
        kind = kind,
        thumbPath = thumbPath,
        fileModifiedAt = if (kind == PreservedAudio.KIND_IMAGE) file.lastModified() else 0L,
      )
    } catch (error: Exception) {
      Log.e(TAG, "Não foi possível preservar a mídia", error)
      return null
    }
  }

  /**
   * Entra na varredura de recuperação. Um arquivo tocado agora também entra: a cópia
   * confere o tamanho e, se o download ainda crescer, a próxima varredura fica com a maior.
   * Ignorar os últimos 15s fazia a nota sumir quando o inotify perdia o CLOSE_WRITE
   * e o app continuava aberto na aba Áudios.
   *
   * Documento: o WhatsApp costuma preservar o mtime do PDF original (boleto de semanas
   * atrás). Sem creationTime / o carimbo mais recente, a varredura ignorava o arquivo
   * baixado hoje e a aba Docs ficava parada na última data antiga.
   */
  internal fun includeInRecoveryScan(lastModified: Long, length: Long, now: Long): Boolean {
    if (length <= 0L || lastModified <= 0L) return false
    val cutoff = now - INITIAL_SCAN_WINDOW_MS
    val horizon = now + 24L * 60 * 60 * 1000
    return lastModified in cutoff..horizon
  }

  internal fun includeInRecoveryScan(file: File, now: Long): Boolean {
    if (!file.isFile || file.length() <= 0L) return false
    val stamps = fileTimeStamps(file)
    if (stamps.isEmpty()) return false
    val cutoff = now - INITIAL_SCAN_WINDOW_MS
    val horizon = now + 24L * 60 * 60 * 1000
    return stamps.any { it in cutoff..horizon }
  }

  internal fun isAudio(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in AUDIO_EXTENSIONS

  internal fun isImage(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS

  internal fun isDocument(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in DOCUMENT_EXTENSIONS

  internal fun isVideo(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS

  /** Observador ao vivo: áudio, imagem e documento (copiados localmente para recuperar apagados). */
  internal fun isMedia(name: String): Boolean = isAudio(name) || isImage(name) || isDocument(name)

  /** Backup no Drive: a mídia copiada localmente mais o vídeo (sem segunda cópia no app). */
  internal fun isAnyMedia(name: String): Boolean = isMedia(name) || isVideo(name)

  internal fun kindOf(name: String): String = when {
    isImage(name) -> PreservedAudio.KIND_IMAGE
    isDocument(name) -> PreservedAudio.KIND_DOCUMENT
    isVideo(name) -> PreservedAudio.KIND_VIDEO
    else -> PreservedAudio.KIND_AUDIO
  }

  internal fun packageOf(path: String): String {
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    return if (lower.contains("com.whatsapp.w4b") || lower.contains("whatsapp business")) {
      "com.whatsapp.w4b"
    } else {
      "com.whatsapp"
    }
  }

  internal fun originOf(path: String): String {
    // Caminhos do Android usam sempre '/'; normalizamos para o teste rodar também no host.
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    return if (lower.contains("/sent/")) PreservedAudio.ORIGIN_SENT else PreservedAudio.ORIGIN_RECEIVED
  }

  /** Gera uma miniatura JPEG pequena de uma imagem já copiada. Devolve o caminho ou null. */
  private fun writeThumbnail(context: Context, imageFile: File, id: String): String? {
    return try {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFile(imageFile.absolutePath, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

      var sample = 1
      while (bounds.outWidth / (sample * 2) >= THUMB_TARGET_PX &&
        bounds.outHeight / (sample * 2) >= THUMB_TARGET_PX
      ) {
        sample *= 2
      }

      val options = BitmapFactory.Options().apply { inSampleSize = sample }
      val bitmap = BitmapFactory.decodeFile(imageFile.absolutePath, options) ?: return null
      val thumbDir = File(context.filesDir, THUMB_DIR).apply { mkdirs() }
      val thumbFile = File(thumbDir, "$id.jpg")
      thumbFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out) }
      bitmap.recycle()
      thumbFile.absolutePath
    } catch (_: Exception) {
      null
    }
  }

  /** Extrai um quadro JPEG do vídeo copiado para aparecer na galeria e no visualizador. */
  private fun writeVideoThumbnail(context: Context, videoFile: File, id: String): String? {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(videoFile.absolutePath)
      val raw = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
      val maxDim = maxOf(raw.width, raw.height)
      val bitmap = if (maxDim > THUMB_TARGET_PX && maxDim > 0) {
        val scale = THUMB_TARGET_PX.toFloat() / maxDim.toFloat()
        val scaled = Bitmap.createScaledBitmap(
          raw,
          (raw.width * scale).toInt().coerceAtLeast(1),
          (raw.height * scale).toInt().coerceAtLeast(1),
          true,
        )
        if (scaled !== raw) raw.recycle()
        scaled
      } else {
        raw
      }
      val thumbDir = File(context.filesDir, THUMB_DIR).apply { mkdirs() }
      val thumbFile = File(thumbDir, "$id.jpg")
      thumbFile.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out) }
      bitmap.recycle()
      thumbFile.absolutePath
    } catch (_: Throwable) {
      null
    } finally {
      runCatching { retriever.release() }
    }
  }

  /**
   * Horário em que esta instalação passou a incluir pastas accounts no backup do Drive.
   * Gravado uma vez; arquivos em accounts mais antigos que isto não entram na lista
   * (não sobem nem entram em "Verificar backup"). Cartões, abas e cópia local não usam isto.
   */
  fun ensureAccountsBackupCutoff(context: Context): Long {
    val file = File(context.filesDir, ACCOUNTS_BACKUP_CUTOFF_FILE)
    if (file.isFile) {
      return file.readText().trim().toLongOrNull()?.takeIf { it > 0L } ?: file.lastModified()
    }
    val now = System.currentTimeMillis()
    runCatching { file.writeText(now.toString()) }
    return now
  }

  /** Mídia sob `.../accounts/<id>/Media/...` (pessoal ou Business). */
  internal fun isAccountsMediaPath(path: String): Boolean {
    val lower = path.replace('\\', '/').lowercase(Locale.ROOT)
    return lower.contains("/whatsapp/accounts/") || lower.contains("/whatsapp business/accounts/")
  }

  /** Mesma noção de “quando está no disco” que a lista já envia no backup (`originalModifiedAt`). */
  internal fun backupListingMoment(file: File): Long {
    val kind = kindOf(file.name)
    return if (kind == PreservedAudio.KIND_DOCUMENT) recoveryStamp(file) else file.lastModified()
  }

  internal fun includeInAccountsBackupListing(file: File, cutoffAt: Long): Boolean {
    if (!isAccountsMediaPath(file.absolutePath)) return true
    return backupListingMoment(file) >= cutoffAt
  }

  /**
   * Enumera TODA a mídia no disco (áudio, imagem, documento e vídeo) — SEM copiar.
   * Base do backup no Drive: vídeo sobe direto da pasta do WhatsApp, sem cópia no app.
   */
  fun listAllMedia(context: Context): List<Map<String, Any>> {
    if (!isSupported()) return emptyList()
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory() ?: return emptyList()
    val cutoffAt = ensureAccountsBackupCutoff(context)
    return listAllMediaUnder(base, cutoffAt)
  }

  /**
   * Pastas que o backup do Drive e o "Verificar backup" enumeram.
   * Pastas de vídeo entram só aqui (Drive → OtherSide/Vídeos); cópia local / seek continuam
   * desligados com VIDEO_CAPTURE_ENABLED = false. As pastas accounts/<n>/Media entram porque
   * há aparelhos em que toda a mídia está lá (Diagnóstico 1.0.32: accounts/1001) — sem elas
   * o vídeo dessas contas nunca chegava ao Drive.
   */
  internal fun backupListingRoots(base: File): List<File> =
    (CANDIDATE_RELATIVE_ROOTS + DOCUMENT_RELATIVE_ROOTS + VIDEO_RELATIVE_ROOTS + accountMediaRelativeRoots(base))
      .distinct()
      .map { File(base, it) }
      .filter { it.isDirectory }

  internal fun listAllMediaUnder(base: File, accountsCutoffAt: Long? = null): List<Map<String, Any>> {
    val candidates = ArrayList<File>()
    for (root in backupListingRoots(base)) {
      runCatching {
        root.walkTopDown()
          .filter { it.isFile && it.length() > 0L && isAnyMedia(it.name) }
          .forEach(candidates::add)
      }
    }
    // Mais recentes primeiro: o teto não pode esconder o áudio de hoje atrás de 20 mil arquivos velhos.
    candidates.sortByDescending { it.lastModified() }

    val out = ArrayList<Map<String, Any>>()
    val seen = HashSet<String>()
    for (file in candidates) {
      if (accountsCutoffAt != null && !includeInAccountsBackupListing(file, accountsCutoffAt)) continue
      if (out.size >= MAX_LIST) break
      val id = hash(sourceKey(file))
      if (!seen.add(id)) continue
      val kind = kindOf(file.name)
      val moment = backupListingMoment(file)
      out.add(
        mapOf(
          "id" to id,
          "uri" to "file://${file.absolutePath}",
          "fileName" to file.name,
          "kind" to kind,
          "originalModifiedAt" to moment,
          "sizeBytes" to file.length(),
        ),
      )
    }
    return out
  }

  /**
   * Identidade estável: caminho + tamanho. A data de modificação fica de fora porque o
   * WhatsApp regrava o mesmo arquivo (o lastModified muda e o tamanho não) e isso fazia
   * o backup enviar a mesma nota de voz várias vezes. Chaves antigas, com o horário no
   * final, ainda contam como o mesmo arquivo.
   */
  private fun queryDisplayName(context: Context, uri: Uri): String? {
    return try {
      context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return null
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index < 0) null else cursor.getString(index)
      }
    } catch (_: Exception) {
      null
    }
  }

  private fun findSaved(context: Context, identity: String, size: Long): PreservedAudio? =
    PreservedAudioStore.getAll(context).firstOrNull { sameSourceFile(it.sourceKey, identity, size) }

  private fun findByPath(context: Context, path: String, size: Long): PreservedAudio? =
    PreservedAudioStore.getAll(context).firstOrNull { sameSourceFile(it.sourceKey, path, size) }

  private fun sourceKey(file: File): String = "${file.absolutePath}|${file.length()}"

  internal fun sameSourceFile(storedKey: String, path: String, size: Long): Boolean {
    if (path.isEmpty() || size <= 0L || storedKey.isEmpty()) return false
    if (storedKey == "$path|$size") return true
    return storedKey.startsWith("$path|$size|")
  }

  private fun hash(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
  }

  /** Pastas que o Diagnóstico lista (Documents / Images / Audio / Voice Notes + Private/Sent + accounts). */
  fun diagnosticRelativeRoots(): List<String> {
    @Suppress("DEPRECATION")
    val base = Environment.getExternalStorageDirectory()
    val accounts = if (base != null) accountMediaRelativeRoots(base) else emptyList()
    return (CANDIDATE_RELATIVE_ROOTS + DOCUMENT_RELATIVE_ROOTS + DOWNLOAD_DOCUMENT_RELATIVE_ROOTS + accounts)
      .distinct()
  }

  fun diagnosticFileStamps(file: File): LongArray = fileTimeStamps(file)

  fun diagnosticDocumentFoldersReadable(): Boolean = documentFoldersReadable()

  fun diagnosticCanReadDocuments(context: Context): Boolean = canReadDocuments(context)

  fun diagnosticState(context: Context): String {
    val pendingDocs: Int
    val pendingImages: Int
    val observed: Int
    synchronized(lock) {
      pendingDocs = pendingNoticeDocuments.size
      pendingImages = pendingNoticeImages.size
    }
    synchronized(observerLock) { observed = observedPaths.size }
    return "allFiles=${isSupported()} observedRoots=$observed " +
      "pendingDocuments=$pendingDocs pendingImages=$pendingImages " +
      "scanQueued=${scanQueued.get()} documentSeekQueued=${documentSeekQueued.get()} " +
      "imageSeekQueued=${imageSeekQueued.get()} lastError=${lastPreserverError.ifBlank { "-" }} " +
      "docFoldersReadable=${documentFoldersReadable()} " +
      "canReadDocuments=${canReadDocuments(context)} canReadImages=${canReadMediaImages(context)}"
  }

  fun diagnosticDocumentHits(
    context: Context,
    notice: CapturedNotification,
    fileName: String,
  ): List<MediaDiagnosticReport.DiagnosticDocHit> {
    val probe = NoticeDocumentMatch.Notice(
      packageName = notice.packageName,
      receivedAt = notice.receivedAt,
      id = notice.id,
      fileName = fileName,
    )
    return documentFilesMatching(context, listOf(probe)).map { hit ->
      val sameAccount = accountMatchesPath(notice.packageName, hit)
      val decision = NoticeDocumentMatch.decideHit(
        noticeFileName = fileName,
        hitName = hit.name,
        hitMoment = hit.moment,
        noticeReceivedAt = notice.receivedAt,
        sameAccount = sameAccount,
      )
      MediaDiagnosticReport.DiagnosticDocHit(
        name = hit.name,
        moment = hit.moment,
        sameAccount = sameAccount,
        rejectReason = decision.reason,
      )
    }
  }
}
