package br.com.otherside.notificationcapture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class OtherSideNotificationCaptureService : NotificationListenerService() {
  companion object {
    private const val TAG = "OtherSideCapture"
    private val ALLOWED_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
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
    capture(sbn)
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification) {
    // Apagar no WhatsApp atualiza ou tira a notificação. A cópia local não sai;
    // se este aviso ainda trouxer o texto, ele fica. "Mensagem apagada" não o substitui.
    capture(sbn)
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

      var missedVoice = false
      val missedVideos = ArrayList<NoticeVideoMatch.Notice>()
      val incoming = ArrayList<IncomingCapture>(notices.size)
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
        // Áudio ganha do vídeo se os dois couberem na mesma linha. Vídeo no disco não entra aqui.
        val videoSave = if (audio == null && (notice.dataUri.isNotBlank() || notice.extraVideoUris.isNotEmpty())) {
          WhatsAppAudioPreserver.saveNotificationVideos(this, sbn.packageName, draftId, notice)
        } else {
          null
        }
        val copiedAudio = audio?.let { WhatsAppAudioPreserver.saveNotificationAudio(this, it) } != null
        if (mentionsAudio && !copiedAudio) missedVoice = true
        val savedVideo = videoSave is VideoSave.Saved
        val kept = NotificationVideo.keepAfterRead(notice, savedVideo) ?: continue
        val id = if (kept.message == notice.message) draftId else NotificationContent.idFor(sbn.packageName, sbn.key, kept)
        val declaredVideo = savedVideo || NotificationVideo.isVideoNotice(kept.message) ||
          kept.mimeType.substringBefore(';').trim().lowercase().startsWith("video/")
        val built = CapturedNotification(
          id = id,
          conversation = kept.conversation,
          sender = kept.sender,
          message = kept.message,
          receivedAt = kept.receivedAt,
          packageName = sbn.packageName,
          isDemo = false,
          audioStatus = when {
            copiedAudio || savedVideo -> AudioAttachmentDiagnostics.SAVED
            videoSave is VideoSave.Unreadable && declaredVideo -> AudioAttachmentDiagnostics.NOT_ACCESSIBLE
            declaredVideo && videoSave != null -> AudioAttachmentDiagnostics.NOT_PROVIDED
            notice.singleFallback || mentionsAudio ->
              AudioAttachmentDiagnostics.inspect(this, extras, kept.message)
            declaredVideo -> AudioAttachmentDiagnostics.NOT_PROVIDED
            else -> AudioAttachmentDiagnostics.NOT_APPLICABLE
          },
          attachmentKind = if (declaredVideo) PreservedAudio.KIND_VIDEO else "",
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
          piece.lookup?.let(missedVideos::add)
        }
      }
      if (incoming.isEmpty()) return
      val saved = OtherSideNotificationStore.saveIncoming(applicationContext, incoming)
      if (missedVoice) WhatsAppAudioPreserver.watchForIncomingVoice(applicationContext)
      if (missedVideos.isNotEmpty()) {
        WhatsAppAudioPreserver.watchForNoticeVideos(applicationContext, missedVideos)
      }
      val module = OtherSideNotificationCaptureModule.getInstance() ?: return
      saved.forEach(module::emitNotification)
    } catch (error: Exception) {
      Log.e(TAG, "Não foi possível processar a notificação", error)
    }
  }
}
