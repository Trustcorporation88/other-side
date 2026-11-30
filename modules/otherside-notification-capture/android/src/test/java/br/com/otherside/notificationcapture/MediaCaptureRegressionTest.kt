package br.com.otherside.notificationcapture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class MediaCaptureRegressionTest {
  @Test
  fun `foto e nota de voz com uriOnly nao somem na captura`() {
    val photoNotice = ParsedNotice(
      conversation = "Ana",
      sender = "Ana",
      message = "",
      receivedAt = 1_700_000_000_000L,
      matchDeletionByTime = true,
      singleFallback = false,
      dataUri = "content://com.whatsapp.provider.media/item/10",
      mimeType = "image/jpeg",
      uriOnly = true,
    )

    // Sem outras linhas de texto: aproveita EXTRA_TEXT ou cai em "📷 Foto"
    val withFallback = NotificationVideo.keepAfterMediaRead(
      notice = photoNotice,
      savedVideo = false,
      copiedAudio = false,
      hasOtherTextLines = false,
      fallbackText = "📷 Foto",
    )
    assertEquals("📷 Foto", withFallback?.message)

    val withoutFallback = NotificationVideo.keepAfterMediaRead(
      notice = photoNotice,
      savedVideo = false,
      copiedAudio = false,
      hasOtherTextLines = false,
      fallbackText = "",
    )
    assertEquals("📷 Foto", withoutFallback?.message)

    // Miniatura extra ao lado de outra linha de texto continua descartada (sem cartão fantasma)
    val extraThumb = NotificationVideo.keepAfterMediaRead(
      notice = photoNotice,
      savedVideo = false,
      copiedAudio = false,
      hasOtherTextLines = true,
      fallbackText = "Enviou um vídeo",
    )
    assertNull(extraThumb)

    // Nota de voz copiada sem texto não pode sumir
    val audioNotice = photoNotice.copy(mimeType = "audio/ogg")
    val keptAudio = NotificationVideo.keepAfterMediaRead(
      notice = audioNotice,
      savedVideo = false,
      copiedAudio = true,
      hasOtherTextLines = true,
      fallbackText = "",
    )
    assertEquals("Mensagem de voz", keptAudio?.message)
  }

  @Test
  fun `mesma midia enviada do Business para o Pessoal nao bloqueia a copia recebida`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)

    val sent = PreservedAudio(
      id = "biz-sent",
      sourceKey = "/storage/emulated/0/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Images/Sent/IMG-20261130-WA0001.jpg|12345",
      fileName = "IMG-20261130-WA0001.jpg",
      localPath = "/tmp/biz.jpg",
      sizeBytes = 12345,
      sourcePackage = "com.whatsapp.w4b",
      origin = PreservedAudio.ORIGIN_SENT,
      originalModifiedAt = 1_700_000_000_000L,
      preservedAt = 1_700_000_000_000L,
      kind = PreservedAudio.KIND_IMAGE,
    )
    assertTrue(PreservedAudioStore.save(context, sent))

    // Mesma conta e mesma origem: bloqueia duplicata em O(1)
    assertTrue(
      PreservedAudioStore.hasSameNameAndSize(
        context,
        "IMG-20261130-WA0001.jpg",
        12345,
        "com.whatsapp.w4b",
        PreservedAudio.ORIGIN_SENT,
      ),
    )

    // Conta pessoal (received): NÃO pode ser bloqueada pela cópia sent do Business!
    assertFalse(
      PreservedAudioStore.hasSameNameAndSize(
        context,
        "IMG-20261130-WA0001.jpg",
        12345,
        "com.whatsapp",
        PreservedAudio.ORIGIN_RECEIVED,
      ),
    )

    // Mesma conta, origem diferente (received vs sent): também não bloqueia
    assertFalse(
      PreservedAudioStore.hasSameNameAndSize(
        context,
        "IMG-20261130-WA0001.jpg",
        12345,
        "com.whatsapp.w4b",
        PreservedAudio.ORIGIN_RECEIVED,
      ),
    )
  }

  @Test
  fun `avisos repetidos de foto, audio e video em horarios diferentes nao se apagam`() {
    val photo1 = NotificationFingerprint.dedupKey("com.whatsapp", "Ana", "Ana", "📷 Foto", 1_000L)
    val photo2 = NotificationFingerprint.dedupKey("com.whatsapp", "Ana", "Ana", "📷 Foto", 5_000L)
    val photoReplay = NotificationFingerprint.dedupKey("com.whatsapp", "Ana", "Ana", "📷 Foto", 1_000L)
    assertNotEquals(photo1, photo2)
    assertEquals(photo1, photoReplay)

    val vid1 = NotificationFingerprint.dedupKey("com.whatsapp", "Amor", "Amor", "Vídeo", 10_000L)
    val vid2 = NotificationFingerprint.dedupKey("com.whatsapp", "Amor", "Amor", "Vídeo", 20_000L)
    assertNotEquals(vid1, vid2)

    val audio1 = NotificationFingerprint.dedupKey("com.whatsapp", "Caio", "Caio", "🎤 Mensagem de voz (0:12)", 30_000L)
    val audio2 = NotificationFingerprint.dedupKey("com.whatsapp", "Caio", "Caio", "🎤 Mensagem de voz (0:12)", 40_000L)
    // Áudio genérico ainda usa o horário; documento com nome não (coberto em NoticeDocumentMatchTest).
    assertNotEquals(audio1, audio2)
  }

  @Test
  fun `envio de video com contagem 1 de 2 e emoji cria cartao na conversa`() {
    val oneOfTwo = WhatsAppSystemNotice.videoSend(
      "WhatsApp",
      "WhatsApp",
      "WhatsApp",
      "Enviando 1 de 2 vídeos para Amor",
    )
    assertEquals("Amor", oneOfTwo?.chat)
    assertEquals(2, oneOfTwo?.count)

    val withEmoji = WhatsAppSystemNotice.videoSend(
      "WhatsApp Business",
      "WhatsApp Business",
      "WhatsApp Business",
      "🎥 Enviando vídeo para Cliente...",
    )
    assertEquals("Cliente", withEmoji?.chat)
    assertEquals(1, withEmoji?.count)
  }

  @Test
  fun `video copiado por aviso guarda messageId direto no indice e no mapa`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val at = 1_700_000_000_000L
    val file = File(context.cacheDir, "com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent/VID_20261001.mp4").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(64) { 3 })
      setLastModified(at + 2_000)
    }

    val copied = WhatsAppAudioPreserver.copyAssignedNoticeVideos(
      context,
      listOf(NoticeVideoMatch.Notice("com.whatsapp", at, "sent-video|abc", outgoing = true, slots = 1)),
      listOf(file),
    )

    assertEquals(1, copied.size)
    assertEquals("sent-video|abc", copied[0].messageId)
    assertEquals("sent-video|abc", copied[0].toMap()["messageId"])
    assertEquals(PreservedAudio.ORIGIN_SENT, copied[0].origin)

    val stored = PreservedAudioStore.find(context, copied[0].id)
    assertNotNull(stored)
    assertEquals("sent-video|abc", stored?.messageId)
  }

  @Test
  fun `documento do aviso e copiado com messageId e nome do PDF`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val pdfBytes = "%PDF-1.4 boleto".toByteArray()
    val notice = ParsedNotice(
      conversation = "CFL",
      sender = "Luiz Gianelli",
      message = "Luiz Gianelli: 📄 Boleto 11_2026.pdf",
      receivedAt = 1_700_000_000_000L,
      matchDeletionByTime = true,
      singleFallback = false,
      dataUri = "content://com.whatsapp.provider.media/item/doc1",
      mimeType = "application/pdf",
    )
    // Sem ContentResolver real: grava via writeNotificationMedia (mesmo caminho do save).
    val saved = WhatsAppAudioPreserver.writeNotificationMedia(
      context,
      IncomingAudio(
        uri = notice.dataUri,
        mimeType = notice.mimeType,
        packageName = "com.whatsapp",
        receivedAt = notice.receivedAt,
        messageId = "msg-doc-cfl",
        kind = PreservedAudio.KIND_DOCUMENT,
      ),
      displayName = "Boleto 11_2026.pdf",
      input = ByteArrayInputStream(pdfBytes),
    ).media
    assertNotNull(saved)
    assertEquals(PreservedAudio.KIND_DOCUMENT, saved?.kind)
    assertEquals("Boleto 11_2026.pdf", saved?.fileName)
    assertEquals("msg-doc-cfl", saved?.messageId)
  }

  @Test
  fun `writeNotificationMedia grava foto valida e recusa bytes invalidos`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(32) { 1 }
    val notImage = "hello world not an image".toByteArray()

    val saved = WhatsAppAudioPreserver.writeNotificationMedia(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/img1",
        mimeType = "image/jpeg",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_000_000L,
        messageId = "msg-img-1",
        kind = PreservedAudio.KIND_IMAGE,
      ),
      displayName = "IMG-20261130-WA0001.jpg",
      input = ByteArrayInputStream(jpeg),
    ).media

    assertNotNull(saved)
    assertEquals(PreservedAudio.KIND_IMAGE, saved?.kind)
    assertEquals("msg-img-1", saved?.messageId)

    val rejected = WhatsAppAudioPreserver.writeNotificationMedia(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/bad",
        mimeType = "image/jpeg",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_000_000L,
        messageId = "msg-bad",
        kind = PreservedAudio.KIND_IMAGE,
      ),
      displayName = null,
      input = ByteArrayInputStream(notImage),
    ).media
    assertNull(rejected)
  }

  @Test
  fun `video live e copiado para o indice mesmo sem aviso pendente`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val video = File(context.cacheDir, "WhatsApp/Media/WhatsApp Video/VID-20261130-WA0007.mp4").apply {
      parentFile?.mkdirs()
      // Cabeçalho ftyp mínimo para passar a checagem de bytes de vídeo se usada.
      writeBytes(
        byteArrayOf(
          0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        ) + ByteArray(64) { 9 },
      )
      setLastModified(System.currentTimeMillis())
    }

    // Simula o caminho de recuperação: copyToApp via preserve do índice (write + save).
    val incoming = IncomingAudio(
      uri = "file://${video.absolutePath}",
      mimeType = "video/mp4",
      packageName = "com.whatsapp",
      receivedAt = System.currentTimeMillis(),
      messageId = "",
      kind = PreservedAudio.KIND_VIDEO,
      origin = PreservedAudio.ORIGIN_RECEIVED,
    )
    val saved = WhatsAppAudioPreserver.writeNotificationMedia(
      context,
      incoming,
      displayName = video.name,
      input = video.inputStream(),
    ).media
    assertNotNull(saved)
    assertEquals(PreservedAudio.KIND_VIDEO, saved?.kind)
    assertTrue(PreservedAudioStore.getAll(context).any { it.kind == PreservedAudio.KIND_VIDEO })
  }

  @Test
  fun `foto do aviso atualiza messageId mesmo quando o id do cartao muda`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(24) { 2 }

    val draft = WhatsAppAudioPreserver.writeNotificationMedia(
      context,
      IncomingAudio(
        uri = "content://com.whatsapp.provider.media/item/img-draft",
        mimeType = "image/jpeg",
        packageName = "com.whatsapp",
        receivedAt = 1_700_000_000_100L,
        messageId = "draft-photo",
        kind = PreservedAudio.KIND_IMAGE,
      ),
      displayName = "IMG-20261130-WA0099.jpg",
      input = ByteArrayInputStream(jpeg),
    ).media
    assertNotNull(draft)
    assertEquals("draft-photo", draft?.messageId)

    WhatsAppAudioPreserver.updateNotificationMediaMessageId(context, draft!!.id, "final-photo")
    val updated = PreservedAudioStore.find(context, draft.id)
    assertEquals("final-photo", updated?.messageId)
    assertEquals("final-photo", updated?.toMap()?.get("messageId"))
  }

  @Test
  fun `diagnostico 1030 foto saved sem messageId religa pelo indice`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)
    val at = 1_700_000_000_000L

    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = "photo-16-15",
          conversation = "Grupo",
          sender = "Fulano",
          message = "📷 Enviou uma foto",
          receivedAt = at,
          packageName = "com.whatsapp.w4b",
          isDemo = false,
          audioStatus = AudioAttachmentDiagnostics.SAVED,
          attachmentKind = PreservedAudio.KIND_IMAGE,
        ),
      ),
    )
    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "img-orphan",
          sourceKey = "/storage/emulated/0/Pictures/WhatsApp/IMG-20261130-WA0123.jpg|217536",
          fileName = "IMG-20261130-WA0123.jpg",
          localPath = "/tmp/img-orphan.jpg",
          sizeBytes = 217536,
          sourcePackage = "com.whatsapp.w4b",
          origin = PreservedAudio.ORIGIN_RECEIVED,
          originalModifiedAt = at + 15_597,
          preservedAt = at + 16_000,
          kind = PreservedAudio.KIND_IMAGE,
          messageId = "",
        ),
      ),
    )

    WhatsAppAudioPreserver.seekNoticeImages(
      context,
      listOf(NoticeImageMatch.Notice("com.whatsapp.w4b", at, "photo-16-15")),
    )

    assertEquals("photo-16-15", PreservedAudioStore.find(context, "img-orphan")?.messageId)
  }

  @Test
  fun `stamp de foto nao rouba messageId de outro cartao`() {
    val context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)
    val at = 1_700_000_000_000L

    assertTrue(
      PreservedAudioStore.save(
        context,
        PreservedAudio(
          id = "img-owned",
          sourceKey = "/path/IMG-owned.jpg|100",
          fileName = "IMG-owned.jpg",
          localPath = "/tmp/owned.jpg",
          sizeBytes = 100,
          sourcePackage = "com.whatsapp",
          origin = PreservedAudio.ORIGIN_RECEIVED,
          originalModifiedAt = at + 1_000,
          preservedAt = at + 1_000,
          kind = PreservedAudio.KIND_IMAGE,
          messageId = "owner-notice",
        ),
      ),
    )
    assertTrue(
      OtherSideNotificationStore.save(
        context,
        CapturedNotification(
          id = "thief-notice",
          conversation = "Chat",
          sender = "A",
          message = "📷 Enviou uma foto",
          receivedAt = at,
          packageName = "com.whatsapp",
          isDemo = false,
          audioStatus = AudioAttachmentDiagnostics.NOT_PROVIDED,
          attachmentKind = PreservedAudio.KIND_IMAGE,
        ),
      ),
    )

    WhatsAppAudioPreserver.seekNoticeImages(
      context,
      listOf(NoticeImageMatch.Notice("com.whatsapp", at, "thief-notice")),
    )

    assertEquals("owner-notice", PreservedAudioStore.find(context, "img-owned")?.messageId)
    assertTrue(
      PreservedAudioStore.getAll(context).none { it.messageId == "thief-notice" },
    )
  }
}
