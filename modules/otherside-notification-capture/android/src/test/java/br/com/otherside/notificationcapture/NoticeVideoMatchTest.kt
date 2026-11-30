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
  fun `tentativa posterior acha o download depois de 30 minutos e nao inventa`() {
    val later = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-late.mp4",
      at + 2 * 60 * 60 * 1000,
    )
    val tooLate = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-next.mp4",
      at + 7 * 60 * 60 * 1000,
    )
    val before = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-old.mp4",
      at - 3 * 60 * 60 * 1000,
    )
    val sent = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-sent.mp4",
      at + 2 * 60 * 60 * 1000,
    )
    val business = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/VID-biz.mp4",
      at + 2 * 60 * 60 * 1000,
    )
    val notice = listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "flavio"))
    val files = listOf(later, tooLate, before, sent, business)

    val chosen = NoticeVideoMatch.assign(notice, files, NoticeVideoMatch.LATER_AFTER_MS)
    assertEquals(later.path, chosen.single().second.path)

    val firstPass = NoticeVideoMatch.assign(notice, files)
    assertTrue(firstPass.isEmpty())
  }

  @Test
  fun `data de entrada recente vale quando o arquivo guarda o horario de quem enviou`() {
    val added = at + 20_000
    val stamp = NoticeVideoMatch.observedAt(at, longArrayOf(at - 5 * 60 * 60 * 1000, added))
    assertEquals(added, stamp)
    assertEquals(0L, NoticeVideoMatch.observedAt(at, longArrayOf(at - 5 * 60 * 60 * 1000)))
  }

  @Test
  fun `sem DATE_ADDED o mtime antigo do remetente nao casa — falso ainda nao baixado`() {
    // Reproduce: arquivo já no disco, lastModified = horário de quem enviou (horas antes).
    val senderTime = at - 5 * 60 * 60 * 1000
    assertEquals(0L, NoticeVideoMatch.observedAt(at, longArrayOf(senderTime)))
    assertEquals(
      0L,
      NoticeVideoMatch.bestStamp(longArrayOf(at), longArrayOf(senderTime), NoticeVideoMatch.BEFORE_MS, NoticeVideoMatch.LATER_AFTER_MS),
    )
    // Com a data de entrada (MediaStore DATE_ADDED), o mesmo arquivo casa.
    val downloadedAt = at + 90_000
    assertEquals(
      downloadedAt,
      NoticeVideoMatch.bestStamp(
        longArrayOf(at),
        longArrayOf(senderTime, downloadedAt),
        NoticeVideoMatch.BEFORE_MS,
        NoticeVideoMatch.LATER_AFTER_MS,
      ),
    )
  }

  @Test
  fun `pastas Business e Sent sao aceitas — nao exige WhatsApp Business Video`() {
    val receivedBiz =
      "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/VID-1.mp4"
    val sentBiz =
      "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/Sent/VID-2.mp4"
    val privateClip =
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Private/VID-3.mp4"
    assertTrue(NoticeVideoMatch.accepts("com.whatsapp.w4b", receivedBiz))
    assertTrue(NoticeVideoMatch.accepts(NoticeVideoMatch.Notice("com.whatsapp.w4b", at, "out", outgoing = true), sentBiz))
    assertTrue(NoticeVideoMatch.accepts("com.whatsapp", privateClip))
    assertTrue(!NoticeVideoMatch.accepts("com.whatsapp", receivedBiz))
  }

  @Test
  fun `motivo do cartao separa permissao, download e nao encontrado`() {
    assertTrue(!NoticeVideoMatch.canSearchVideos(false, NoticeVideoMatch.VideoAccess.NONE))
    assertTrue(!NoticeVideoMatch.canSearchVideos(false, NoticeVideoMatch.VideoAccess.PARTIAL))
    assertTrue(NoticeVideoMatch.canSearchVideos(false, NoticeVideoMatch.VideoAccess.FULL))
    assertTrue(NoticeVideoMatch.canSearchVideos(true, NoticeVideoMatch.VideoAccess.NONE))

    assertEquals(
      NoticeVideoMatch.STATUS_NO_PERMISSION,
      NoticeVideoMatch.reason(false, false, at, at),
    )
    assertEquals(
      NoticeVideoMatch.STATUS_NOT_DOWNLOADED,
      NoticeVideoMatch.reason(true, true, at + 60_000, at),
    )
    assertEquals(
      NoticeVideoMatch.STATUS_NOT_FOUND,
      NoticeVideoMatch.reason(true, true, at + NoticeVideoMatch.LATER_AFTER_MS + 1, at),
    )
    assertEquals(
      NoticeVideoMatch.STATUS_NO_PERMISSION,
      NoticeVideoMatch.reason(true, false, at + NoticeVideoMatch.LATER_AFTER_MS + 1, at),
    )
  }

  @Test
  fun `nao baixa um video ja copiado e para depois de nao encontrado`() {
    assertTrue(NoticeVideoMatch.needsLookup("not_provided", true, at, at + 60_000))
    assertTrue(!NoticeVideoMatch.needsLookup("saved", true, at, at + 60_000))
    assertTrue(!NoticeVideoMatch.needsLookup(NoticeVideoMatch.STATUS_NOT_FOUND, true, at, at + 60_000))
    assertTrue(!NoticeVideoMatch.needsLookup("not_provided", false, at, at))
    assertTrue(
      NoticeVideoMatch.needsLookup(
        NoticeVideoMatch.STATUS_NO_PERMISSION,
        true,
        at,
        at + 24L * 60 * 60 * 1000,
      ),
    )
    assertTrue(!NoticeVideoMatch.replaceStatus("saved", NoticeVideoMatch.STATUS_NOT_FOUND))
    assertTrue(NoticeVideoMatch.replaceStatus("not_provided", NoticeVideoMatch.STATUS_NOT_DOWNLOADED))
    assertTrue(!NoticeVideoMatch.replaceStatus("not_accessible", NoticeVideoMatch.STATUS_NOT_FOUND))
    assertTrue(NoticeVideoMatch.replaceStatus("not_accessible", "saved"))
  }

  @Test
  fun `envio pega so os videos de enviados da mesma conta`() {
    val sentA = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-A.mp4",
      at + 1_000,
    )
    val sentB = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID-B.mp4",
      at + 4_000,
    )
    val received = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-in.mp4",
      at + 500,
    )
    val businessSent = candidate(
      "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Video/Sent/VID-biz.mp4",
      at + 1_000,
    )
    val assigned = NoticeVideoMatch.assign(
      listOf(
        NoticeVideoMatch.Notice("com.whatsapp", at, "amor", outgoing = true, slots = 2),
        NoticeVideoMatch.Notice("com.whatsapp", at, "flavio"),
      ),
      listOf(sentA, sentB, received, businessSent),
    )
    assertEquals(
      setOf(sentA.path, sentB.path),
      assigned.filter { it.first.id == "amor" }.map { it.second.path }.toSet(),
    )
    assertEquals(received.path, assigned.single { it.first.id == "flavio" }.second.path)

    val business = NoticeVideoMatch.assign(
      listOf(NoticeVideoMatch.Notice("com.whatsapp.w4b", at, "biz", outgoing = true, slots = 1)),
      listOf(sentA, businessSent),
    )
    assertEquals(businessSent.path, business.single().second.path)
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
