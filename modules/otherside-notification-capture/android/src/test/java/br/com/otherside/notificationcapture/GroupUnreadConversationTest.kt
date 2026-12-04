package br.com.otherside.notificationcapture

import android.content.Context
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GroupUnreadConversationTest {
  private val context: Context = RuntimeEnvironment.getApplication()

  @Test
  fun `titulos literais dos prints perdem o contador`() {
    val samples = listOf(
      "REPUBLICA EEL (35 mensagens)",
      "REPUBLICA EEL (34 mensagens)",
      "PM 🔥🔥 RAIZZZ 🔗🔗 (4 mensagens)",
      "PM 🔥🔥 RAIZZZ 🔗🔗 (3 mensagens)",
      "PM 🔥🔥 RAIZZZ 🔗🔗 (2 mensagens)",
    )
    val expected = listOf(
      "REPUBLICA EEL",
      "REPUBLICA EEL",
      "PM 🔥🔥 RAIZZZ 🔗🔗",
      "PM 🔥🔥 RAIZZZ 🔗🔗",
      "PM 🔥🔥 RAIZZZ 🔗🔗",
    )
    assertEquals(expected, samples.map(NotificationContent::stableConversationTitle))
  }

  @Test
  fun `contador no titulo nao separa mais na dedup`() {
    val first = NotificationFingerprint.dedupKey(
      packageName = "com.whatsapp",
      conversation = "PM 🔥🔥 RAIZZZ 🔗🔗 (4 mensagens)",
      sender = "Bambi",
      message = "💜 Enviou uma figurinha",
      receivedAt = 1_735_299_120_000L,
    )
    val second = NotificationFingerprint.dedupKey(
      packageName = "com.whatsapp",
      conversation = "PM 🔥🔥 RAIZZZ 🔗🔗 (3 mensagens)",
      sender = "Bambi",
      message = "💜 Enviou uma figurinha",
      receivedAt = 1_735_299_120_000L,
    )
    assertEquals(first, second)
  }

  @Test
  fun `aviso novo com outro contador atualiza o mesmo cartao`() {
    val key = "0|com.whatsapp|grp|pm"
    fun incoming(unread: Int, id: String): IncomingCapture {
      val parsed = NotificationContent.parse(
        postTime = 1_735_299_120_000L,
        title = "PM 🔥🔥 RAIZZZ 🔗🔗 ($unread mensagens)",
        text = "💜 Enviou uma figurinha",
        bigText = "",
        lines = emptyList(),
        conversationTitle = "PM 🔥🔥 RAIZZZ 🔗🔗 ($unread mensagens)",
        messaging = listOf(
          MessagingLine("💜 Enviou uma figurinha", 1_735_299_120_000L, "Bambi"),
        ),
      ).single()
      val computedId = NotificationContent.idFor("com.whatsapp", key, parsed)
      return IncomingCapture(
        notification = CapturedNotification(
          id = id,
          conversation = "PM 🔥🔥 RAIZZZ 🔗🔗 ($unread mensagens)",
          sender = parsed.sender,
          message = parsed.message,
          receivedAt = parsed.receivedAt,
          packageName = "com.whatsapp",
          isDemo = false,
          audioStatus = if (unread == 4) AudioAttachmentDiagnostics.SAVED else AudioAttachmentDiagnostics.NOT_APPLICABLE,
          attachmentKind = PreservedAudio.KIND_IMAGE,
        ),
        matchDeletionByTime = parsed.matchDeletionByTime,
      )
    }

    val first = CapturedMessageLog.incorporate(JSONArray(), listOf(incoming(4, "old-id")))
    val second = CapturedMessageLog.incorporate(first.records, listOf(incoming(3, computedWrongId(key))))

    assertEquals(1, second.records.length())
    val row = second.records.getJSONObject(0)
    assertEquals("PM 🔥🔥 RAIZZZ 🔗🔗", row.getString("conversation"))
    assertEquals(AudioAttachmentDiagnostics.SAVED, row.getString("audioStatus"))
    assertEquals("old-id", row.getString("id"))
  }

  @Test
  fun `migrate colapsa fotos do grupo Republica com ids diferentes`() {
    OtherSideNotificationStore.clear(context)
    val records = JSONArray()
    records.put(
      noticeJson(
        id = "photo-a",
        conversation = "REPUBLICA EEL (35 mensagens)",
        receivedAt = 46_000L,
        audioStatus = AudioAttachmentDiagnostics.SAVED,
      ),
    )
    records.put(
      noticeJson(
        id = "photo-b",
        conversation = "REPUBLICA EEL (34 mensagens)",
        receivedAt = 46_000L,
        audioStatus = AudioAttachmentDiagnostics.NOT_APPLICABLE,
      ),
    )
    context.getSharedPreferences("otherside_notification_capture", Context.MODE_PRIVATE).edit()
      .putString("records", records.toString())
      .remove("migration_unread_suffix_v1")
      .apply()

    val shown = OtherSideNotificationStore.getAll(context)
    assertEquals(1, shown.size)
    assertEquals("REPUBLICA EEL", shown[0].conversation)
    assertEquals("photo-a", shown[0].id)
    assertEquals(AudioAttachmentDiagnostics.SAVED, shown[0].audioStatus)
  }

  @Test
  fun `nao colapsa duas mensagens de texto diferentes no mesmo horario`() {
    OtherSideNotificationStore.clear(context)
    val records = JSONArray()
    records.put(
      noticeJson(
        id = "a",
        conversation = "REPUBLICA EEL (35 mensagens)",
        message = "Acertei",
        receivedAt = 3_19_000L,
      ),
    )
    records.put(
      noticeJson(
        id = "b",
        conversation = "REPUBLICA EEL (34 mensagens)",
        message = "Outro texto",
        receivedAt = 3_19_000L,
      ),
    )
    context.getSharedPreferences("otherside_notification_capture", Context.MODE_PRIVATE).edit()
      .putString("records", records.toString())
      .remove("migration_unread_suffix_v1")
      .apply()

    assertEquals(2, OtherSideNotificationStore.getAll(context).size)
  }

  private fun computedWrongId(key: String): String {
    val parsed = NotificationContent.parse(
      postTime = 1_735_299_120_000L,
      title = "PM 🔥🔥 RAIZZZ 🔗🔗 (3 mensagens)",
      text = "💜 Enviou uma figurinha",
      bigText = "",
      lines = emptyList(),
      conversationTitle = "PM 🔥🔥 RAIZZZ 🔗🔗 (3 mensagens)",
      messaging = listOf(
        MessagingLine("💜 Enviou uma figurinha", 1_735_299_120_000L, "Bambi"),
      ),
    ).single()
    return NotificationContent.idFor("com.whatsapp", key, parsed)
  }

  private fun noticeJson(
    id: String,
    conversation: String,
    receivedAt: Long,
    message: String = "📷 Enviou uma foto",
    audioStatus: String = AudioAttachmentDiagnostics.NOT_APPLICABLE,
  ) = CapturedNotification(
    id = id,
    conversation = conversation,
    sender = "~ Eng Reginaldo F Costa",
    message = message,
    receivedAt = receivedAt,
    packageName = "com.whatsapp",
    isDemo = false,
    audioStatus = audioStatus,
    attachmentKind = PreservedAudio.KIND_IMAGE,
  ).toJson()
}