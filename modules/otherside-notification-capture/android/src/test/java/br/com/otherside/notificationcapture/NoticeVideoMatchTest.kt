package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeVideoMatchTest {
  private val at = 1_700_000_000_000L

  @Test
  fun `escolhe o video novo da mesma conta e nao inventa`() {
    val personal = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261129-WA0001.mp4",
      at + 4_000,
    )
    val older = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261120-WA0001.mp4",
      at - 3 * 60 * 60 * 1000,
    )
    val sent = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-20261129-WA0009.mp4",
      at + 1_000,
    )
    val business = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/VID-20261129-WA0002.mp4",
      at + 2_000,
    )
    val camera = candidate(
      "/storage/emulated/0/DCIM/Camera/VID.mp4",
      at + 1_000,
    )
    val files = listOf(personal, older, sent, business, camera)

    val flavio = NoticeVideoMatch.assign(
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio")),
      files,
    )
    assertEquals(personal.path, flavio.single().second.path)

    val none = NoticeVideoMatch.assign(
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at - 5 * 60 * 60 * 1000, "vazio")),
      files,
    )
    assertTrue(none.isEmpty())

    val businessNotice = NoticeVideoMatch.assign(
      listOf(NoticeVideoMatch.Notice("com.whatsapp.w4b", at, "business")),
      files,
    )
    assertEquals(business.path, businessNotice.single().second.path)
  }

  @Test
  fun `dois avisos pegam videos diferentes`() {
    val first = candidate(
      "/storage/emulated/0/WhatsApp/Media/WhatsApp Video/VID-A.mp4",
      at + 5_000,
    )
    val second = candidate(
      "/storage/emulated/0/WhatsApp/Media/WhatsApp Video/VID-B.mp4",
      at + 50_000,
    )
    val assigned = NoticeVideoMatch.assign(
      listOf(
        NoticeVideoMatch.Notice("com.whatsapp", at, "um"),
        NoticeVideoMatch.Notice("com.whatsapp", at + 48_000, "dois"),
      ),
      listOf(first, second),
    )
    assertEquals(setOf("um", "dois"), assigned.map { it.first.id }.toSet())
    assertEquals(first.path, assigned.first { it.first.id == "um" }.second.path)
    assertEquals(second.path, assigned.first { it.first.id == "dois" }.second.path)
  }

  @Test
  fun `caminho legado do business nao cai na conta pessoal`() {
    val legacy = "/storage/emulated/0/WhatsApp Business/Media/WhatsApp Video/VID.mp4"
    assertEquals("com.whatsapp.w4b", WhatsAppAudioPreserver.packageOf(legacy))
    assertTrue(NoticeVideoMatch.accepts("com.whatsapp.w4b", legacy))
    assertTrue(!NoticeVideoMatch.accepts("com.whatsapp", legacy))
  }

  private fun candidate(path: String, modifiedAt: Long) =
    NoticeVideoMatch.Candidate(path, modifiedAt, 120_000)
}
