package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
}
