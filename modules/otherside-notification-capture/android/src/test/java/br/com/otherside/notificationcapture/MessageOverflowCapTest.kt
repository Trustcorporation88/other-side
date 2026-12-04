package br.com.otherside.notificationcapture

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
class MessageOverflowCapTest {
  @Test
  fun `mensagem que passaria do teto vai para overflow e nao some`() {
    val context = RuntimeEnvironment.getApplication()
    OtherSideNotificationStore.clear(context)
    MessageOverflowStore.clearForTests(context)

    val records = JSONArray()
    repeat(200) { index ->
      records.put(
        CapturedNotification(
          id = "keep-$index",
          conversation = "Grupo",
          sender = "Ana",
          message = "msg $index",
          receivedAt = 10_000L + index,
          packageName = "com.whatsapp",
          isDemo = false,
        ).toJson(),
      )
    }
    records.put(
      CapturedNotification(
        id = "evicted-1",
        conversation = "Grupo",
        sender = "Ana",
        message = "msg velha",
        receivedAt = 1L,
        packageName = "com.whatsapp",
        isDemo = false,
      ).toJson(),
    )

    val capped = NotificationAccountCap.capWithEviction(records)
    assertEquals(200, capped.kept.length())
    assertEquals(1, capped.evicted.size)
    assertEquals("evicted-1", capped.evicted[0].id)

    MessageOverflowStore.append(context, capped.evicted)
    assertEquals(1, MessageOverflowStore.count(context))
    assertTrue(OtherSideNotificationStore.getAll(context).none { it.id == "evicted-1" })
    assertEquals("evicted-1", MessageOverflowStore.readAll(context).single().id)
  }
}