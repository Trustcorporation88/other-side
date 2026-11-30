package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecentMediaFilesTest {
  @get:Rule
  val folder = TemporaryFolder()

  @Test
  fun `pega so os N mais recentes sem precisar ordenar a arvore toda`() {
    val root = folder.newFolder("images")
    for (index in 1..40) {
      File(root, "IMG-$index.jpg").writeText("x")
      File(root, "IMG-$index.jpg").setLastModified(1_700_000_000_000L + index * 1_000L)
    }
    val result = RecentMediaFiles.newest(root, limit = 5, maxVisit = 10_000) {
      it.isFile && it.extension == "jpg"
    }
    assertEquals(5, result.files.size)
    assertEquals("IMG-40.jpg", result.files[0].name)
    assertEquals("IMG-36.jpg", result.files[4].name)
    assertFalse(result.truncated)
  }

  @Test
  fun `respeita maxVisit e marca truncated`() {
    val root = folder.newFolder("big")
    for (index in 1..30) {
      File(root, "f-$index.bin").writeBytes(ByteArray(4))
    }
    val result = RecentMediaFiles.newest(root, limit = 3, maxVisit = 8) { it.isFile }
    assertTrue(result.truncated)
    assertTrue(result.visited <= 8)
    assertTrue(result.files.size <= 3)
  }

  @Test
  fun `formatError inclui classe e frames`() {
    val text = RecentMediaFiles.formatError(IllegalStateException("boom"))
    assertTrue(text.contains("IllegalStateException"))
    assertTrue(text.contains("boom"))
  }
}
