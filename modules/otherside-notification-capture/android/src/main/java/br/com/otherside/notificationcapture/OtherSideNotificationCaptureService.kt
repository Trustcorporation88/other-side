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
      val incoming = notices.map { notice ->
        val id = NotificationContent.idFor(sbn.packageName, sbn.key, notice)
        val mentionsAudio = AudioAttachmentDiagnostics.mentionsAudio(notice.message)
        val audio = NotificationAudio.incoming(sbn.packageName, id, notice)
        // Áudio ganha do vídeo se os dois couberem na mesma linha. Vídeo no disco não entra aqui.
        val video = if (audio == null) NotificationVideo.incoming(sbn.packageName, id, notice) else null
        val copied = (audio ?: video)?.let { WhatsAppAudioPreserver.saveNotificationAudio(this, it) } != null
        if (mentionsAudio && !copied) missedVoice = true
        IncomingCapture(
          notification = CapturedNotification(
            id = id,
            conversation = notice.conversation,
            sender = notice.sender,
            message = notice.message,
            receivedAt = notice.receivedAt,
            packageName = sbn.packageName,
            isDemo = false,
            audioStatus = when {
              copied -> AudioAttachmentDiagnostics.SAVED
              video != null -> AudioAttachmentDiagnostics.NOT_ACCESSIBLE
              notice.singleFallback || mentionsAudio ->
                AudioAttachmentDiagnostics.inspect(this, extras, notice.message)
              NotificationVideo.isVideoNotice(notice.message) ->
                AudioAttachmentDiagnostics.NOT_PROVIDED
              else -> AudioAttachmentDiagnostics.NOT_APPLICABLE
            },
            attachmentKind = if (video != null) PreservedAudio.KIND_VIDEO else "",
          ),
          matchDeletionByTime = notice.matchDeletionByTime,
        )
      }
      if (missedVoice) WhatsAppAudioPreserver.watchForIncomingVoice(applicationContext)
      val saved = OtherSideNotificationStore.saveIncoming(applicationContext, incoming)
      val module = OtherSideNotificationCaptureModule.getInstance() ?: return
      saved.forEach(module::emitNotification)
    } catch (error: Exception) {
      Log.e(TAG, "Não foi possível processar a notificação", error)
    }
  }
}
