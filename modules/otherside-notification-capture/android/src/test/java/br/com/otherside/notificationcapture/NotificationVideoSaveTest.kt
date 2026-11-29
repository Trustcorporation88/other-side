package br.com.otherside.notificationcapture

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationVideoSaveTest {
  @Test
  fun `copia cada video do aviso e nao apaga audio nem video ja salvo`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val olderDir = File(context.filesDir, "preserved_audio").apply { mkdirs() }
    val olderFile = File(olderDir, "antigo.opus")
    olderFile.writeBytes(byteArrayOf(1, 2, 3, 4))
    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "antigo",
          sourceKey = "/storage/emulated/0/WhatsApp/Media/WhatsApp Voice Notes/202611/PTT-20261120-WA0001.opus|4",
          fileName = "PTT-20261120-WA0001.opus",
          localPath = olderFile.absolutePath,
          sizeBytes = 4,
          sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_RECEIVED,
          originalModifiedAt = 1_600_000_000_000L,
          preservedAt = 1_600_000_000_000L,
          kind = PreservedAudio.KIND_AUDIO,
        ),
      ),
    )

    val saved = (1..4).map { index ->
      WhatsAppAudioPreserver.writeNotificationAudio(
        context,
        IncomingAudio(
          uri = "content://com.whatsapp.w4b.provider.media/item/$index",
          mimeType = "video/mp4",
          packageName = "com.whatsapp.w4b",
          receivedAt = 1_700_000_000_000L,
          messageId = "album",
          kind = PreservedAudio.KIND_VIDEO,
        ),
        displayName = "VID-20261129-WA000$index.mp4",
        input = ByteArrayInputStream(ByteArray(20 + index) { index.toByte() }),
      )
    }

    assertEquals(4, saved.filterNotNull().size)
    assertEquals(4, saved.mapNotNull { it?.id }.toSet().size)
    saved.forEach { video ->
      assertNotNull(video)
      assertEquals(PreservedAudio.KIND_VIDEO, video!!.kind)
      assertEquals("com.whatsapp.w4b", video.sourcePackage)
      assertTrue(video.fileName.startsWith("VID-20261129-WA000"))
      assertTrue(File(video.localPath).isFile)
      assertEquals(video.sizeBytes, File(video.localPath).length())
    }

    val again = WhatsAppAudioPreserver.writeNotificationAudio(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.w4b.provider.media/item/1",
        mimeType = "video/mp4",
        packageName = "com.whatsapp.w4b",
        receivedAt = 1_700_000_000_000L,
        messageId = "album",
        kind = PreservedAudio.KIND_VIDEO,
      ),
      displayName = "VID-20261129-WA0001.mp4",
      input = ByteArrayInputStream(ByteArray(21) { 1 }),
    )
    assertEquals(saved[0]?.id, again?.id)

    val personal = WhatsAppAudioPreserver.writeNotificationAudio(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/9",
        mimeType = "video/mp4",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_100_000L,
        messageId = "pessoal",
        kind = PreservedAudio.KIND_VIDEO,
      ),
      displayName = null,
      input = ByteArrayInputStream(ByteArray(12) { 9 }),
    )
    assertEquals("com.whatsapp", personal?.sourcePackage)
    assertEquals(PreservedAudio.KIND_VIDEO, personal?.kind)
    assertNotEquals(saved[0]?.id, personal?.id)

    assertNull(
      WhatsAppAudioPreserver.writeNotificationAudio(
        context,
        IncomingAudio(
          uri = "content://com.whatsapp.w4b/vazio",
          mimeType = "video/mp4",
          packageName = "com.whatsapp.w4b",
          receivedAt = 1_700_000_200_000L,
          messageId = "vazio",
          kind = PreservedAudio.KIND_VIDEO,
        ),
        displayName = null,
        input = ByteArrayInputStream(ByteArray(0)),
      ),
    )

    val all = PreservedAudioStore.getAll(context)
    assertTrue(all.any { it.id == "antigo" && it.kind == PreservedAudio.KIND_AUDIO })
    assertEquals(5, all.count { it.kind == PreservedAudio.KIND_VIDEO })
    assertTrue(olderFile.isFile)
    assertEquals(4, olderFile.length())
  }

  @Test
  fun `jpeg nao vira video e bytes ftyp com mime de foto sao copiados`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(24)
    val mp4 = byteArrayOf(0, 0, 0, 0x20) + "ftypisom".toByteArray() + ByteArray(16)
    assertNull(video(context, "content://com.whatsapp/item/jpeg", "image/jpeg", "thumb", jpeg))
    assertNull(video(context, "content://com.whatsapp/item/falso", "video/mp4", "falso", jpeg))
    assertEquals(0, PreservedAudioStore.getAll(context).count { it.kind == PreservedAudio.KIND_VIDEO })

    val fromThumb = video(context, "content://com.whatsapp.provider.media/item/52", "image/jpeg", "real", mp4)
    val fromBlank = video(context, "content://com.whatsapp.w4b.provider.media/item/53", "", "outro", mp4)
    assertEquals(PreservedAudio.KIND_VIDEO, fromThumb?.kind)
    assertEquals("com.whatsapp", fromThumb?.sourcePackage)
    assertEquals(PreservedAudio.KIND_VIDEO, fromBlank?.kind)
    assertEquals("com.whatsapp.w4b", fromBlank?.sourcePackage)
    assertEquals(mp4.size.toLong(), File(fromThumb!!.localPath).length())
    assertEquals(2, PreservedAudioStore.getAll(context).count { it.kind == PreservedAudio.KIND_VIDEO })
  }

  @Test
  fun `dois uris do mesmo aviso gravam so o que e video`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    Robolectric.buildContentProvider(FdVideoProvider::class.java).create("com.whatsapp.provider.media")
    val notice = ParsedNotice(
      conversation = "Ana",
      sender = "Ana",
      message = "Enviou um vídeo",
      receivedAt = 1_700_000_000_000L,
      matchDeletionByTime = true,
      singleFallback = false,
      dataUri = "content://com.whatsapp.provider.media/item/thumb",
      mimeType = "image/jpeg",
      extraVideoUris = listOf("content://com.whatsapp.provider.media/item/52" to ""),
    )
    val saved = WhatsAppAudioPreserver.saveNotificationVideos(context, "com.whatsapp", "dois", notice)
    assertTrue(saved is VideoSave.Saved)
    val media = (saved as VideoSave.Saved).media
    assertEquals(PreservedAudio.KIND_VIDEO, media.kind)
    assertTrue(File(media.localPath).length() > 8L)
    assertEquals(1, PreservedAudioStore.getAll(context).count { it.kind == PreservedAudio.KIND_VIDEO })
  }

  private fun video(
    context: android.content.Context,
    uri: String,
    mime: String,
    messageId: String,
    bytes: ByteArray,
  ): PreservedAudio? = WhatsAppAudioPreserver.writeNotificationAudio(
    context,
    IncomingAudio(
      uri = uri,
      mimeType = mime,
      packageName = if (uri.contains("w4b")) "com.whatsapp.w4b" else "com.whatsapp",
      receivedAt = 1_700_000_000_000L,
      messageId = messageId,
      kind = PreservedAudio.KIND_VIDEO,
    ),
    displayName = null,
    input = ByteArrayInputStream(bytes),
  )
}

/** O stream comum não abre; o vídeo só existe em openFile. */
class FdVideoProvider : ContentProvider() {
  override fun onCreate(): Boolean = true

  override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

  override fun getType(uri: Uri): String? = if (uri.lastPathSegment == "thumb") "image/jpeg" else "video/mp4"

  override fun insert(uri: Uri, values: ContentValues?): Uri? = null

  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

  override fun openAssetFile(uri: Uri, mode: String): android.content.res.AssetFileDescriptor? = null

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    val video = uri.lastPathSegment != "thumb"
    val file = File(context!!.cacheDir, if (video) "clip.mp4" else "thumb.jpg")
    val mp4 = byteArrayOf(0, 0, 0, 0x20) + "ftypisom".toByteArray() + ByteArray(16)
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(24)
    file.writeBytes(if (video) mp4 else jpeg)
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
  }
}
