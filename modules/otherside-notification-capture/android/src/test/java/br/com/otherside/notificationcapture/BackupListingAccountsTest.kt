package br.com.otherside.notificationcapture

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Lista do backup no Drive (`getAllWhatsAppMedia`), que também alimenta o "Verificar backup".
 * Nomes, tamanhos e pastas literais do Diagnóstico 1.0.32 (`diagnostico-1902.md`, SM-S948B):
 * toda a mídia do Business está em `Android/media/com.whatsapp/WhatsApp/accounts/1001/Media`
 * e as pastas `WhatsApp Business/Media` estão vazias.
 */
class BackupListingAccountsTest {
  @get:Rule
  val storage = TemporaryFolder()

  private val account = "Android/media/com.whatsapp/WhatsApp/accounts/1001/Media"

  /** Arquivo com o tamanho real, sem gravar o conteúdo (esparso). */
  private fun put(relative: String, size: Long, modifiedAt: Long = 1_796_000_000_000L): File {
    val file = File(storage.root, relative)
    file.parentFile!!.mkdirs()
    RandomAccessFile(file, "rw").use { it.setLength(size) }
    file.setLastModified(modifiedAt)
    return file
  }

  /** Cutoff antes dos mtimes de teste (1_796_000_000_000): inclui arquivos em accounts na lista. */
  private val beforeTestFiles = 1_795_000_000_000L

  private fun listed(cutoffAt: Long? = beforeTestFiles): Map<String, Map<String, Any>> =
    WhatsAppAudioPreserver.listAllMediaUnder(storage.root, cutoffAt).associateBy { it["fileName"] as String }

  @Test
  fun `1902 videos em accounts 1001 entram na lista do backup`() {
    // diagnóstico linhas 314, 317 e 319: raiz, Private e Sent de WhatsApp Video
    put("$account/WhatsApp Video/VID-20261129-WA0073.mp4", 10_112_420L)
    put("$account/WhatsApp Video/Private/VID-20261130-WA0111.mp4", 3_264_081L)
    put("$account/WhatsApp Video/Sent/VID-20261129-WA0076.mp4", 3_440_787L)

    val items = listed()

    assertEquals(
      setOf("VID-20261129-WA0073.mp4", "VID-20261130-WA0111.mp4", "VID-20261129-WA0076.mp4"),
      items.keys,
    )
    val video = items.getValue("VID-20261129-WA0073.mp4")
    assertEquals(PreservedAudio.KIND_VIDEO, video["kind"])
    assertEquals(10_112_420L, video["sizeBytes"])
    assertEquals(
      "file://${File(storage.root, "$account/WhatsApp Video/VID-20261129-WA0073.mp4").absolutePath}",
      video["uri"],
    )
  }

  @Test
  fun `1902 foto documento e audio em accounts 1001 entram na lista do backup`() {
    put("$account/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg", 87_834L)
    put("$account/WhatsApp Documents/Private/documento-2.pdf", 55_489L)
    put("$account/WhatsApp Voice Notes/202648/PTT-20261130-WA0007.opus", 398_298L)

    val items = listed()

    assertEquals(PreservedAudio.KIND_IMAGE, items.getValue("IMG-20261130-WA0100.jpg")["kind"])
    assertEquals(PreservedAudio.KIND_DOCUMENT, items.getValue("documento-2.pdf")["kind"])
    assertEquals(PreservedAudio.KIND_AUDIO, items.getValue("PTT-20261130-WA0007.opus")["kind"])
    assertEquals(55_489L, items.getValue("documento-2.pdf")["sizeBytes"])
  }

  @Test
  fun `conta secundaria do Business tambem entra`() {
    put(
      "Android/media/com.whatsapp.w4b/WhatsApp Business/accounts/1002/Media/WhatsApp Video/VID-20261130-WA0018.mp4",
      2_630_796L,
    )
    assertEquals(setOf("VID-20261130-WA0018.mp4"), listed().keys)
  }

  @Test
  fun `pastas padrao continuam listadas e cada arquivo aparece uma vez`() {
    put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261101-WA0070.mp4", 1_025_014L)
    put("Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images/Private/IMG-20261130-WA0120.jpg", 96_754L)
    // Private e Sent são listadas à parte e também percorridas pela pasta de cima.
    put("$account/WhatsApp Images/Private/IMG-20261130-WA0099.jpg", 70_001L)
    put("$account/WhatsApp Video/VID-20261129-WA0068.mp4", 20_685_073L)

    val all = WhatsAppAudioPreserver.listAllMediaUnder(storage.root, beforeTestFiles)

    assertEquals(
      listOf(
        "IMG-20261130-WA0099.jpg",
        "IMG-20261130-WA0120.jpg",
        "VID-20261101-WA0070.mp4",
        "VID-20261129-WA0068.mp4",
      ),
      all.map { it["fileName"] as String }.sorted(),
    )
  }

  @Test
  fun `mais recentes primeiro juntando pastas padrao e accounts`() {
    put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261101-WA0070.mp4", 1_025_014L, 1_795_000_000_000L)
    put("$account/WhatsApp Video/Private/VID-20261130-WA0111.mp4", 3_264_081L, 1_796_070_354_774L)
    put("$account/WhatsApp Video/VID-20261129-WA0073.mp4", 10_112_420L, 1_795_989_683_430L)

    assertEquals(
      listOf("VID-20261130-WA0111.mp4", "VID-20261129-WA0073.mp4", "VID-20261101-WA0070.mp4"),
      WhatsAppAudioPreserver.listAllMediaUnder(storage.root, beforeTestFiles).map { it["fileName"] as String },
    )
  }

  @Test
  fun `historico em accounts 1001 antes do cutoff fica fora do backup mas padrao continua`() {
    // Cutoff = “agora” da 1.0.35: arquivos do Diagnóstico 1902 (nov/2026) não sobem.
    val cutoffAt = 1_796_500_000_000L
    put("$account/WhatsApp Video/VID-20261129-WA0073.mp4", 10_112_420L)
    put("$account/WhatsApp Images/Sent/IMG-20261130-WA0100.jpg", 87_834L)
    put("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/VID-20261101-WA0070.mp4", 1_025_014L, 1_795_000_000_000L)

    val names = WhatsAppAudioPreserver.listAllMediaUnder(storage.root, cutoffAt)
      .map { it["fileName"] as String }

    assertEquals(listOf("VID-20261101-WA0070.mp4"), names)
  }

  @Test
  fun `accounts 1001 depois do cutoff entra foto video documento e audio`() {
    val cutoffAt = 1_796_500_000_000L
    val after = cutoffAt + 60_000L
    put("$account/WhatsApp Video/VID-20261201-WA0001.mp4", 2_000_000L, after)
    put("$account/WhatsApp Images/Sent/IMG-20261201-WA0002.jpg", 50_000L, after)
    put("$account/WhatsApp Documents/Private/novo.pdf", 12_345L, after)
    put("$account/WhatsApp Voice Notes/202649/PTT-20261201-WA0003.opus", 80_000L, after)

    assertEquals(
      setOf("VID-20261201-WA0001.mp4", "IMG-20261201-WA0002.jpg", "novo.pdf", "PTT-20261201-WA0003.opus"),
      listed(cutoffAt).keys,
    )
  }

  @Test
  fun `arquivo vazio outro tipo e outras pastas da conta ficam de fora`() {
    put("$account/WhatsApp Video/VID-20261130-WA0087.mp4", 0L)
    put("$account/WhatsApp Video/.nomedia", 4L)
    put("$account/WhatsApp Stickers/STK-20261130-WA0001.webp", 12_000L)
    put("Android/media/com.whatsapp/WhatsApp/accounts/1001/Databases/msgstore.db.crypt15", 5_000L)

    assertTrue(listed().isEmpty())
  }
}
