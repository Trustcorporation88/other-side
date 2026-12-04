package br.com.otherside.notificationcapture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import expo.modules.interfaces.permissions.Permissions
import expo.modules.kotlin.Promise
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OtherSideNotificationCaptureModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("OtherSideNotificationCapture")

    Events(
      "onNotificationCaptured",
      "onAudioPreserved",
      "onGalleryChanged",
      "onWhatsAppVideoReady",
      "onNotificationsRestored",
      "onMessageOverflow",
    )

    OnCreate {
      instance = this@OtherSideNotificationCaptureModule
      appContext.reactContext?.let(WhatsAppAudioPreserver::start)
    }

    OnDestroy {
      GalleryWatch.stop(appContext.reactContext)
      if (instance === this@OtherSideNotificationCaptureModule) instance = null
    }

    Function("isListenerEnabled") {
      appContext.reactContext?.let(::isListenerEnabled) ?: false
    }

    Function("openNotificationSettings") {
      val context = appContext.reactContext ?: return@Function Unit
      context.startActivity(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
      )
      Unit
    }

    Function("getCapturedNotifications") {
      val context = appContext.reactContext ?: return@Function emptyList<Map<String, Any>>()
      OtherSideNotificationStore.getAll(context).map { it.toMap() }
    }

    Function("getMessageOverflow") {
      val context = appContext.reactContext ?: return@Function emptyList<Map<String, Any>>()
      MessageOverflowStore.readAll(context).map { it.toMap() }
    }

    Function("clearMessageOverflow") { ids: List<String> ->
      val context = appContext.reactContext ?: return@Function Unit
      MessageOverflowStore.removeIds(context, ids)
      Unit
    }

    Function("getMessageOverflowCount") {
      val context = appContext.reactContext ?: return@Function 0
      MessageOverflowStore.count(context)
    }

    Function("deleteCapturedNotification") { id: String ->
      appContext.reactContext?.let { OtherSideNotificationStore.delete(it, id) }
      Unit
    }

    Function("clearCapturedNotifications") {
      appContext.reactContext?.let(OtherSideNotificationStore::clear)
      Unit
    }

    Function("restoreCapturedNotifications") { raw: String ->
      val context = appContext.reactContext ?: return@Function MessageHistoryMerge.FAILED
      val outcome = OtherSideNotificationStore.restore(context, raw)
      if (outcome == MessageHistoryMerge.RESTORED) {
        runCatching { this@OtherSideNotificationCaptureModule.emitNotificationsRestored() }
      }
      outcome
    }

    Function("isAudioPreservationSupported") {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    Function("hasAllFilesAccess") {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
    }

    Function("requestAllFilesAccess") {
      val context = appContext.reactContext ?: return@Function Unit
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val scoped = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
          data = Uri.fromParts("package", context.packageName, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
          context.startActivity(scoped)
        } catch (_: Exception) {
          context.startActivity(
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
              addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
          )
        }
      }
      Unit
    }

    Function("startAudioPreservation") {
      appContext.reactContext?.let(WhatsAppAudioPreserver::start)
      Unit
    }

    AsyncFunction("getAllWhatsAppMedia") Coroutine { ->
      val context = appContext.reactContext ?: return@Coroutine emptyList<Map<String, Any>>()
      withContext(Dispatchers.IO) {
        WhatsAppAudioPreserver.listAllMedia(context)
      }
    }

    Function("hasGalleryAccess") {
      val context = appContext.reactContext ?: return@Function false
      GalleryBackup.hasAccess(context)
    }

    Function("getVideoAccessStatus") {
      val context = appContext.reactContext ?: return@Function "none"
      if (WhatsAppAudioPreserver.isSupported()) return@Function "full"
      when (WhatsAppAudioPreserver.videoAccess(context)) {
        NoticeVideoMatch.VideoAccess.FULL -> "full"
        NoticeVideoMatch.VideoAccess.PARTIAL -> "partial"
        NoticeVideoMatch.VideoAccess.NONE -> "none"
      }
    }

    Function("openAppSettings") {
      val context = appContext.reactContext ?: return@Function Unit
      context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.fromParts("package", context.packageName, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
      )
      Unit
    }

    Function("isOnWifi") {
      val context = appContext.reactContext ?: return@Function false
      GalleryBackup.isOnWifi(context)
    }

    Function("isCharging") {
      val context = appContext.reactContext ?: return@Function false
      GalleryBackup.isCharging(context)
    }

    Function("startGalleryWatch") {
      appContext.reactContext?.let(GalleryWatch::start)
      Unit
    }

    Function("stopGalleryWatch") {
      GalleryWatch.stop(appContext.reactContext)
      Unit
    }

    AsyncFunction("requestGalleryAccess") { promise: Promise ->
      Permissions.askForPermissionsWithPermissionsManager(
        appContext.permissions,
        promise,
        *GalleryBackup.permissionNames(),
      )
    }

    Function("openContentUri") { uriString: String, mimeType: String ->
      val activity = appContext.currentActivity ?: return@Function false
      val uri = Uri.parse(uriString)
      if (uri.scheme != "content" && uri.scheme != "file") return@Function false
      val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType.ifBlank { "application/octet-stream" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      try {
        activity.startActivity(Intent.createChooser(view, "Abrir"))
        true
      } catch (_: Exception) {
        false
      }
    }

    AsyncFunction("getGalleryBackupItems") Coroutine { includeWhatsApp: Boolean ->
      val context = appContext.reactContext ?: return@Coroutine emptyList<Map<String, Any>>()
      withContext(Dispatchers.IO) {
        GalleryBackup.list(context, includeWhatsApp)
      }
    }

    AsyncFunction("deleteGalleryItems") Coroutine { uris: List<String> ->
      val context = appContext.reactContext ?: return@Coroutine 0
      withContext(Dispatchers.IO) {
        GalleryBackup.deleteItems(context, uris)
      }
    }

    Function("getPreservedAudios") {
      val context = appContext.reactContext ?: return@Function emptyList<Map<String, Any>>()
      PreservedAudioStore.getAll(context).map { it.toMap() }
    }

    Function("getPreservedAudioUri") { id: String ->
      val context = appContext.reactContext ?: return@Function null
      val audio = PreservedAudioStore.find(context, id) ?: return@Function null
      if (File(audio.localPath).isFile) "file://${audio.localPath}" else null
    }

    Function("getOriginalMediaUri") { id: String ->
      val context = appContext.reactContext ?: return@Function null
      PreservedAudioStore.originalFile(context, id)?.let { "file://${it.absolutePath}" }
    }

    Function("deletePreservedAudio") { id: String ->
      val context = appContext.reactContext ?: return@Function Unit
      PreservedAudioStore.find(context, id)?.let { runCatching { File(it.localPath).delete() } }
      PreservedAudioStore.delete(context, id)
      Unit
    }

    Function("clearPreservedAudios") {
      val context = appContext.reactContext ?: return@Function Unit
      PreservedAudioStore.getAll(context).forEach { runCatching { File(it.localPath).delete() } }
      PreservedAudioStore.clear(context)
      Unit
    }

    AsyncFunction("buildMediaDiagnosticReport") Coroutine { appVersion: String, versionCode: Int ->
      val context = appContext.reactContext ?: return@Coroutine emptyMap<String, Any>()
      withContext(Dispatchers.IO) {
        MediaDiagnosticReport.buildToFile(context, appVersion, versionCode).toMap()
      }
    }

    Function("shareMediaDiagnosticFile") { path: String ->
      val activity = appContext.currentActivity ?: return@Function false
      val file = File(path)
      if (!file.isFile || file.length() <= 0L) return@Function false
      // Mesmo FileProvider do expo-file-system (cacheDir permitido).
      val uri = FileProvider.getUriForFile(
        activity,
        "${activity.packageName}.FileSystemFileProvider",
        file,
      )
      val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "OtherSide Diagnóstico")
        clipData = android.content.ClipData.newUri(activity.contentResolver, file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      }
      try {
        activity.startActivity(Intent.createChooser(send, "OtherSide Diagnóstico"))
        true
      } catch (_: Exception) {
        false
      }
    }
  }

  internal fun emitNotification(notification: CapturedNotification) {
    sendEvent("onNotificationCaptured", notification.toMap())
  }

  internal fun emitNotificationsRestored() {
    sendEvent("onNotificationsRestored", mapOf("at" to System.currentTimeMillis()))
  }

  internal fun emitMessageOverflow() {
    sendEvent("onMessageOverflow", mapOf("at" to System.currentTimeMillis()))
  }

  internal fun emitAudioPreserved(audio: PreservedAudio) {
    sendEvent("onAudioPreserved", audio.toMap())
  }

  internal fun emitGalleryChanged() {
    sendEvent("onGalleryChanged", mapOf("at" to System.currentTimeMillis()))
  }

  internal fun emitWhatsAppVideoReady() {
    sendEvent("onWhatsAppVideoReady", mapOf("at" to System.currentTimeMillis()))
  }

  companion object {
    @Volatile
    private var instance: OtherSideNotificationCaptureModule? = null

    fun getInstance(): OtherSideNotificationCaptureModule? = instance

    fun requestRebind(context: Context) {
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
        requestRebindStatic(context)
      }
    }

    private fun requestRebindStatic(context: Context) {
      NotificationListenerServiceBridge.requestRebind(
        context,
        OtherSideNotificationCaptureService::class.java,
      )
    }
  }

  private fun isListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
      context.contentResolver,
      "enabled_notification_listeners",
    ) ?: return false
    return enabled.split(":").any { component ->
      component.startsWith("${context.packageName}/")
    }
  }
}

private object NotificationListenerServiceBridge {
  fun requestRebind(context: Context, serviceClass: Class<*>) {
    android.service.notification.NotificationListenerService.requestRebind(
      ComponentName(context, serviceClass),
    )
  }
}
