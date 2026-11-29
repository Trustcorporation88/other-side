package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CapturedNotificationOrderTest {
  @Test
  fun `a lista sai da mais nova para a mais antiga pelo horario do aviso`() {
    val context = RuntimeEnvironment.getApplication()
    OtherSideNotificationStore.clear(context)
    OtherSideNotificationStore.saveIncoming(context, listOf(notice("voz", "Mensagem de voz (0:03)", 1_000)))
    OtherSideNotificationStore.saveIncoming(context, listOf(notice("link", "Site: www.mevisametal.com.br (0:15)", 3_000)))
    OtherSideNotificationStore.saveIncoming(context, listOf(notice("video", "Enviou um vídeo (1:53)", 2_000)))

    val shown = OtherSideNotificationStore.getAll(context).map { it.id }
    assertEquals(listOf("link", "video", "voz"), shown)
  }

  private fun notice(id: String, text: String, time: Long) = IncomingCapture(
    notification = CapturedNotification(
      id = id,
      conversation = "FLÁVIO 0223",
      sender = "FLÁVIO 0223",
      message = text,
      receivedAt = time,
      packageName = "com.whatsapp",
      isDemo = false,
    ),
    matchDeletionByTime = true,
  )
}
