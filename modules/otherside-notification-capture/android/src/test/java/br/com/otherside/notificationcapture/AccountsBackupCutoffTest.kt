package br.com.otherside.notificationcapture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountsBackupCutoffTest {
  private val accountsPhoto =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/Sent/IMG.jpg"
  private val standardPhoto =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-old.jpg"
  private val w4bAccountsVideo =
    "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/accounts/1002/Media/WhatsApp Video/V.mp4"

  @Test
  fun `isAccountsMediaPath cobre pessoal accounts 1001 e Business accounts 1002`() {
    assertTrue(WhatsAppAudioPreserver.isAccountsMediaPath(accountsPhoto))
    assertTrue(WhatsAppAudioPreserver.isAccountsMediaPath(w4bAccountsVideo))
    assertFalse(WhatsAppAudioPreserver.isAccountsMediaPath(standardPhoto))
  }

  @Test
  fun `ensureAccountsBackupCutoff grava uma vez e reutiliza o mesmo instante`() {
    val context = RuntimeEnvironment.getApplication()
    val file = File(context.filesDir, "accounts-backup-cutoff.txt")
    file.delete()

    val first = WhatsAppAudioPreserver.ensureAccountsBackupCutoff(context)
    assertTrue(first > 0L)
    assertEquals(first.toString(), file.readText().trim())

    val second = WhatsAppAudioPreserver.ensureAccountsBackupCutoff(context)
    assertEquals(first, second)
  }
}