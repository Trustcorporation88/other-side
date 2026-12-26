package br.com.otherside.notificationcapture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.Executors

class OtherSideNotificationCaptureService : NotificationListenerService() {
  companion object {
    private const val TAG = "OtherSideCapture"
    private val ALLOWED_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
    /**
     * O Android entrega os avisos na thread principal. Copiar anexo e gravar o histórico ali
     * congelava a abertura do app. Uma thread só mantém a ordem de chegada.
     */
    private val captureWorker = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "otherside-notice-worker").apply { isDaemon = true }
    }
  }

  override fun onCreate() {
    super.onCreate()
    // O serviço mantém o processo vivo; aproveitamos para observar a pasta de mídia do WhatsApp.
    WhatsAppAudioPreserver.start(applicationContext)
  }

  override fun onListenerConnected() {
    super.onListenerConnected()
    WhatsAppAudioPreserver.start(applicationContext)
  }

  override fun onNotificationPosted(sbn: StatusBarNotification) {
    captureWorker.execute { capture(sbn) }
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification) {
    // Apagar no WhatsApp atualiza ou tira a notificação. A cópia local não sai;
    // se este aviso ainda trouxer o texto, ele fica. "Mensagem apagada" não o substitui.
    captureWorker.execute { capture(sbn) }
  }

  override fun onListenerDisconnected() {
    super.onListenerDisconnected()
    OtherSideNotificationCaptureModule.requestRebind(this)
  }

  private fun capture(sbn: StatusBarNotification) {
    if (sbn.packageName !in ALLOWED_PACKAGES) return

    try {
      val extras = sbn.notification?.extras ?: return
      val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
      val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
      val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
      val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        ?.map { it.toString() }
        .orEmpty()
      val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty()
      val notices = NotificationContent.parse(
        postTime = sbn.postTime,
        title = title,
        text = text,
        bigText = bigText,
        lines = lines,
        conversationTitle = conversationTitle,
        messaging = NotificationContent.messagingLines(extras),
      )
      if (notices.isEmpty()) return

      // Ao religar, o Android reentrega avisos antigos: vale a hora em que foram publicados.
      val seenAt = System.currentTimeMillis().let { now -> if (sbn.postTime in 1..now) sbn.postTime else now }
      var needMediaScan = false
      val missedVideos = ArrayList<NoticeVideoMatch.Notice>()
      val missedDocuments = ArrayList<NoticeDocumentMatch.Notice>()
      var hasPhoto = false
      val incoming = ArrayList<IncomingCapture>(notices.size)
      val hasOtherTextLines = notices.any { it.message.isNotBlank() }
      val fallbackText = bigText.trim().ifBlank { text.trim() }
      for (raw in notices) {
        val history = NotificationContent.videoUriFromHistory(extras, raw)
        val notice = if (history == null) {
          raw
        } else {
          raw.copy(dataUri = history.first, mimeType = history.second.ifBlank { raw.mimeType })
        }
        val mentionsAudio = AudioAttachmentDiagnostics.mentionsAudio(notice.message)
        val draftId = NotificationContent.idFor(sbn.packageName, sbn.key, notice)
        val audio = NotificationAudio.incoming(sbn.packageName, draftId, notice)
        // Vídeo desligado: não copia URI nem marca attachmentKind/status de vídeo.
        val videoSave = if (
          WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED &&
          audio == null &&
          (notice.dataUri.isNotBlank() || notice.extraVideoUris.isNotEmpty())
        ) {
          WhatsAppAudioPreserver.saveNotificationVideos(this, sbn.packageName, draftId, notice)
        } else {
          null
        }
        val savedAudio = audio?.let { WhatsAppAudioPreserver.saveNotificationAudio(this, it) }
        val copiedAudio = savedAudio != null
        val savedVideo = videoSave is VideoSave.Saved
        val kept = NotificationVideo.keepAfterMediaRead(
          notice = notice,
          savedVideo = savedVideo,
          copiedAudio = copiedAudio,
          hasOtherTextLines = hasOtherTextLines,
          fallbackText = fallbackText,
        ) ?: continue
        val id = if (kept.message == notice.message) draftId else NotificationContent.idFor(sbn.packageName, sbn.key, kept)
        val mimeLower = kept.mimeType.substringBefore(';').trim().lowercase()
        val looksLikeVideo = NotificationVideo.isVideoNotice(kept.message) || mimeLower.startsWith("video/")
        val declaredVideo = WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED && (savedVideo || looksLikeVideo)
        val keptMentionsAudio = mentionsAudio || AudioAttachmentDiagnostics.mentionsAudio(kept.message)
        // Com vídeo desligado, aviso só de vídeo fica texto puro (sem image/document por engano).
        val skipAsPlainVideo = !WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED && looksLikeVideo
        val declaredAudio = !declaredVideo && !skipAsPlainVideo && (
          copiedAudio || keptMentionsAudio || mimeLower.startsWith("audio/") || mimeLower == "application/ogg"
        )
        val declaredImage = !declaredVideo && !skipAsPlainVideo && !declaredAudio &&
          !NotificationVideo.isStickerNotice(kept.message) && (
          mimeLower.startsWith("image/") || NotificationVideo.isImageNotice(kept.message)
        )
        val declaredDocument = !declaredVideo && !skipAsPlainVideo && !declaredAudio && !declaredImage &&
          NotificationVideo.isDocumentNotice(kept.message)
        // Sempre tenta a URI do aviso (com ou sem MANAGE_EXTERNAL_STORAGE): o FileObserver
        // das pastas pode perder eventos no FUSE, e a cópia imediata leva messageId no índice.
        val savedImage = if (declaredImage && kept.dataUri.isNotBlank()) {
          WhatsAppAudioPreserver.saveNotificationImage(this, sbn.packageName, id, kept)
        } else {
          null
        }
        val savedDocument = if (declaredDocument && kept.dataUri.isNotBlank()) {
          WhatsAppAudioPreserver.saveNotificationDocument(this, sbn.packageName, id, kept)
        } else {
          null
        }
        if (videoSave is VideoSave.Saved) {
          WhatsAppAudioPreserver.updateNotificationMediaMessageId(this, videoSave.media.id, id)
        }
        if (savedAudio != null) {
          WhatsAppAudioPreserver.updateNotificationMediaMessageId(this, savedAudio.id, id)
        }
        if (savedImage != null) {
          WhatsAppAudioPreserver.updateNotificationMediaMessageId(this, savedImage.id, id)
        }
        if (savedDocument != null) {
          WhatsAppAudioPreserver.updateNotificationMediaMessageId(this, savedDocument.id, id)
        }
        if ((declaredAudio && !copiedAudio) || (declaredImage && savedImage == null) ||
          (declaredDocument && savedDocument == null)
        ) {
          needMediaScan = true
        }
        if (declaredImage) hasPhoto = true
        if (declaredDocument && savedDocument == null) {
          NoticeDocumentMatch.fileNameFromMessage(kept.message)?.let { fileName ->
            missedDocuments.add(
              NoticeDocumentMatch.Notice(sbn.packageName, kept.receivedAt, id, fileName),
            )
          }
        }
        val built = CapturedNotification(
          id = id,
          conversation = kept.conversation,
          sender = kept.sender,
          message = kept.message,
          receivedAt = kept.receivedAt,
          packageName = sbn.packageName,
          isDemo = false,
          audioStatus = when {
            copiedAudio || savedVideo || savedImage != null || savedDocument != null ->
              AudioAttachmentDiagnostics.SAVED
            skipAsPlainVideo -> AudioAttachmentDiagnostics.NOT_APPLICABLE
            videoSave is VideoSave.Unreadable && declaredVideo -> AudioAttachmentDiagnostics.NOT_ACCESSIBLE
            declaredVideo && videoSave != null -> AudioAttachmentDiagnostics.NOT_PROVIDED
            notice.singleFallback || keptMentionsAudio ->
              AudioAttachmentDiagnostics.inspect(this, extras, kept.message)
            declaredVideo -> AudioAttachmentDiagnostics.NOT_PROVIDED
            declaredDocument -> AudioAttachmentDiagnostics.NOT_PROVIDED
            else -> AudioAttachmentDiagnostics.NOT_APPLICABLE
          },
          attachmentKind = when {
            declaredVideo -> PreservedAudio.KIND_VIDEO
            declaredAudio -> PreservedAudio.KIND_AUDIO
            declaredImage -> PreservedAudio.KIND_IMAGE
            declaredDocument -> PreservedAudio.KIND_DOCUMENT
            else -> ""
          },
          seenAt = seenAt,
          summaryCopy = kept.singleFallback,
        )
        for (piece in WhatsAppSystemNotice.capturesFor(
          sbn.packageName,
          title,
          built,
          declaredVideo,
          savedVideo,
        )) {
          incoming.add(
            IncomingCapture(
              notification = piece.notification,
              matchDeletionByTime = piece.notification.id == id && kept.matchDeletionByTime,
            ),
          )
          if (WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED) {
            piece.lookup?.let(missedVideos::add)
          }
        }
      }
      if (incoming.isEmpty()) return
      val saved = OtherSideNotificationStore.saveIncoming(applicationContext, incoming)
      if (needMediaScan) WhatsAppAudioPreserver.watchForIncomingMedia(applicationContext)
      if (WhatsAppAudioPreserver.VIDEO_CAPTURE_ENABLED && missedVideos.isNotEmpty()) {
        WhatsAppAudioPreserver.watchForNoticeVideos(applicationContext, missedVideos)
      }
      if (hasPhoto) WhatsAppAudioPreserver.watchForNoticeImages(applicationContext)
      if (missedDocuments.isNotEmpty()) {
        WhatsAppAudioPreserver.watchForNoticeDocuments(applicationContext, missedDocuments)
      }
      val module = OtherSideNotificationCaptureModule.getInstance() ?: return
      saved.forEach(module::emitNotification)
    } catch (error: Exception) {
      Log.e(TAG, "Não foi possível processar a notificação", error)
    }
  }
}
