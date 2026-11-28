package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationAudioSaveTest {
  @Test
  fun `copiar o audio do aviso nao apaga o que ja estava no aparelho`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val olderDir = File(context.filesDir, "preserved_audio").apply { mkdirs() }
    val olderFile = File(olderDir, "antigo.opus")
    olderFile.writeBytes(byteArrayOf(1, 2, 3, 4))
    val older = PreservedAudio(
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
    )
    assertTrue(PreservedAudioStore.save(context, older))

    val saved = WhatsAppAudioPreserver.writeNotificationAudio(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/52",
        mimeType = "audio/ogg",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_000_000L,
        messageId = "nota-52",
      ),
      displayName = null,
      input = ByteArrayInputStream(ByteArray(32) { 7 }),
    )

    assertNotNull(saved)
    assertEquals(PreservedAudio.KIND_AUDIO, saved!!.kind)
    assertEquals("com.whatsapp", saved.sourcePackage)
    assertEquals(PreservedAudio.ORIGIN_RECEIVED, saved.origin)
    assertEquals("voz-1700000000000.opus", saved.fileName)
    assertEquals(1_700_000_000_000L, saved.originalModifiedAt)
    assertTrue(File(saved.localPath).isFile)
    assertEquals(32, File(saved.localPath).length())

    val again = WhatsAppAudioPreserver.writeNotificationAudio(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/52",
        mimeType = "audio/ogg",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_000_000L,
        messageId = "nota-52",
      ),
      displayName = "PTT-20261128-WA0008.opus",
      input = ByteArrayInputStream(ByteArray(32) { 7 }),
    )
    assertEquals(saved.id, again?.id)

    val business = WhatsAppAudioPreserver.writeNotificationAudio(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.w4b/item/9",
        mimeType = "audio/ogg",
        packageName = "com.whatsapp.w4b",
        receivedAt = 1_700_000_060_000L,
        messageId = "nota-business",
      ),
      displayName = "AUD-20261128-WA0002.opus",
      input = ByteArrayInputStream(ByteArray(16) { 3 }),
    )
    assertEquals("com.whatsapp.w4b", business?.sourcePackage)
    assertEquals("AUD-20261128-WA0002.opus", business?.fileName)

    assertNull(
      WhatsAppAudioPreserver.writeNotificationAudio(
        context,
        IncomingAudio(
          uri = "content://com.whatsapp/vazio",
          mimeType = "audio/ogg",
          packageName = "com.whatsapp",
          receivedAt = 1_700_000_120_000L,
          messageId = "vazio",
        ),
        displayName = null,
        input = ByteArrayInputStream(ByteArray(0)),
      ),
    )

    val all = PreservedAudioStore.getAll(context)
    assertTrue(all.any { it.id == older.id && it.fileName == older.fileName })
    assertTrue(all.any { it.id == saved.id })
    assertTrue(all.any { it.id == business?.id })
    assertTrue(olderFile.isFile)
    assertEquals(4, olderFile.length())
    assertEquals(3, all.count { it.kind == PreservedAudio.KIND_AUDIO })
  }
}
