package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** O WhatsApp publica a mensagem e, junto, um resumo dela. O resumo criava um segundo cartão. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SummaryCopyTest {
  private val context get() = RuntimeEnvironment.getApplication()
  private val at = System.currentTimeMillis() - 60_000L
  private val photoText = "📷 Enviou uma foto"
  private val photoPath =
    "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/accounts/1001/Media/WhatsApp Images/Private"

  @Before
  fun clean() {
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)
  }

  private fun card(
    id: String,
    sender: String,
    receivedAt: Long,
    conversation: String = "Futebol",
    message: String = photoText,
    copy: Boolean = false,
  ) = CapturedNotification(
    id = id,
    conversation = conversation,
    sender = sender,
    message = message,
    receivedAt = receivedAt,
    packageName = "com.whatsapp",
    isDemo = false,
    attachmentKind = if (message == photoText) PreservedAudio.KIND_IMAGE else "",
    seenAt = receivedAt,
    summaryCopy = copy,
  )

  private fun savePhoto(id: String, number: Int, fileAt: Long, messageId: String = "") {
    val name = "IMG-20261224-WA%04d.jpg".format(number)
    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = id, sourceKey = "$photoPath/$name|${5000 + number}", fileName = name,
          localPath = "/tmp/$name", sizeBytes = 5000L + number, sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_RECEIVED, originalModifiedAt = fileAt, preservedAt = fileAt,
          kind = PreservedAudio.KIND_IMAGE, messageId = messageId, fileModifiedAt = fileAt,
        ),
      ),
    )
  }

  private fun ids() = OtherSideNotificationStore.getAll(context).map { it.id }

  @Test
  fun `resumo do grupo nao vira segundo cartao em nenhuma ordem`() {
    OtherSideNotificationStore.save(context, card("original", "Carlos", at))
    OtherSideNotificationStore.save(context, card("resumo", "Futebol: Carlos", at + 1_000))
    assertEquals(listOf("original"), ids())

    OtherSideNotificationStore.clear(context)
    OtherSideNotificationStore.save(context, card("resumo", "Futebol: Carlos", at + 1_000))
    OtherSideNotificationStore.save(context, card("original", "Carlos", at))
    assertEquals(listOf("original"), ids())
  }

  @Test
  fun `resumo republicado 45 minutos depois nao cria mensagem nova`() {
    OtherSideNotificationStore.save(context, card("original", "Carlos", at - 45 * 60_000L, message = "Feliz Natal"))
    OtherSideNotificationStore.save(context, card("resumo", "Futebol: Carlos", at, message = "Feliz Natal"))
    assertEquals(listOf("original"), ids())
  }

  @Test
  fun `conversa individual usa a marca de resumo`() {
    OtherSideNotificationStore.save(context, card("original", "Ana", at, conversation = "Ana"))
    OtherSideNotificationStore.save(context, card("resumo", "Ana", at + 900, conversation = "Ana", copy = true))
    assertEquals(listOf("original"), ids())
  }

  @Test
  fun `duas fotos seguidas da mesma pessoa continuam dois cartoes`() {
    OtherSideNotificationStore.save(context, card("um", "Carlos", at))
    OtherSideNotificationStore.save(context, card("dois", "Carlos", at + 2_000))
    assertEquals(setOf("um", "dois"), ids().toSet())
  }

  @Test
  fun `resumo sem a mensagem original continua na lista`() {
    OtherSideNotificationStore.save(context, card("resumo", "Futebol: Carlos", at))
    OtherSideNotificationStore.save(context, card("outra", "Bruno", at))
    assertEquals(setOf("resumo", "outra"), ids().toSet())
  }

  @Test
  fun `foto presa no resumo passa para a mensagem original`() {
    savePhoto("foto", 7, at + 1_000, messageId = "resumo")
    OtherSideNotificationStore.save(context, card("resumo", "Futebol: Carlos", at + 1_000))
    OtherSideNotificationStore.save(context, card("original", "Carlos", at))
    OtherSideNotificationStore.getAll(context)
    assertEquals("original", PreservedAudioStore.find(context, "foto")?.messageId)
  }

  @Test
  fun `caso do diagnostico - foto do grupo B nao aparece no grupo A`() {
    OtherSideNotificationStore.save(
      context,
      card("grupo-a", "Republica: Marcos", at - 330_000L, conversation = "Republica"),
    )
    savePhoto("foto-b", 103, at + 1_000, messageId = "grupo-a")
    OtherSideNotificationStore.save(context, card("resumo-b", "Futebol: Carlos", at + 1_000))
    OtherSideNotificationStore.save(context, card("grupo-b", "Carlos", at))

    WhatsAppAudioPreserver.relinkNoticeImages(context)

    assertEquals("grupo-b", PreservedAudioStore.find(context, "foto-b")?.messageId)
    assertEquals(setOf("grupo-a", "grupo-b"), ids().toSet())
    assertEquals(
      AudioAttachmentDiagnostics.SAVED,
      OtherSideNotificationStore.getAll(context).first { it.id == "grupo-b" }.audioStatus,
    )
  }

  @Test
  fun `indice cheio nao copia de novo arquivo mais antigo que todos os guardados`() {
    val limit = PreservedMediaCap.DEFAULT_LIMITS.getValue(PreservedAudio.KIND_DOCUMENT)
    val docs = (1..limit).map { number ->
      PreservedAudio(
        id = "doc-$number", sourceKey = "/docs/$number.pdf|$number", fileName = "$number.pdf",
        localPath = "/tmp/$number.pdf", sizeBytes = number.toLong(), sourcePackage = "com.whatsapp",
        origin = PreservedAudio.ORIGIN_RECEIVED, originalModifiedAt = at + number, preservedAt = at,
        kind = PreservedAudio.KIND_DOCUMENT,
      )
    }
    PreservedAudioStore.saveAll(context, docs.drop(1))
    assertTrue(PreservedAudioStore.hasRoomFor(context, PreservedAudio.KIND_DOCUMENT, at - 1))
    PreservedAudioStore.saveAll(context, docs)
    assertEquals(false, PreservedAudioStore.hasRoomFor(context, PreservedAudio.KIND_DOCUMENT, at - 1))
    assertTrue(PreservedAudioStore.hasRoomFor(context, PreservedAudio.KIND_DOCUMENT, at + limit + 1))
    assertTrue(PreservedAudioStore.hasRoomFor(context, PreservedAudio.KIND_IMAGE, at - 1))
  }
}
