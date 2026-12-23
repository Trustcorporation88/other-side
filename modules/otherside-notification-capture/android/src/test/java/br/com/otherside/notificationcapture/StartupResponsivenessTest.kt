package br.com.otherside.notificationcapture

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A abertura do app ficava parada na splash esperando travas ocupadas com leitura de disco. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StartupResponsivenessTest {
  private lateinit var context: Context

  @Before
  fun setUp() {
    context = RuntimeEnvironment.getApplication()
    PreservedAudioStore.resetForTests(context)
    OtherSideNotificationStore.clear(context)
  }

  private fun lockOf(owner: Any, name: String): Any =
    owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)!!

  /** [prepare] roda já com a trava: nenhum trabalho de fundo de outro teste troca a lista no meio. */
  private fun finishesWhileHeld(lock: Any, prepare: () -> Unit = {}, action: () -> Unit): Boolean {
    val held = CountDownLatch(1)
    val release = CountDownLatch(1)
    val done = CountDownLatch(1)
    thread(isDaemon = true) {
      synchronized(lock) {
        prepare()
        held.countDown()
        release.await(20, TimeUnit.SECONDS)
      }
    }
    assertTrue(held.await(5, TimeUnit.SECONDS))
    thread(isDaemon = true) {
      action()
      done.countDown()
    }
    return done.await(5, TimeUnit.SECONDS).also { release.countDown() }
  }

  private fun media(id: String, messageId: String = "") = PreservedAudio(
    id = id,
    sourceKey = "/wa/$id.jpg|10",
    fileName = "$id.jpg",
    localPath = "/app/$id.jpg",
    sizeBytes = 10,
    sourcePackage = "com.whatsapp",
    origin = PreservedAudio.ORIGIN_RECEIVED,
    originalModifiedAt = 1_000,
    preservedAt = 1_000,
    kind = PreservedAudio.KIND_IMAGE,
    messageId = messageId,
  )

  private fun notice(id: String, at: Long) = IncomingCapture(
    CapturedNotification(id, "Grupo", "Ana", "Mensagem $id", at, "com.whatsapp", false),
    matchDeletionByTime = false,
  )

  @Test
  fun startNaoEsperaORegistroDasPastas() {
    val lock = lockOf(WhatsAppAudioPreserver, "observerLock")
    assertTrue(finishesWhileHeld(lock) { WhatsAppAudioPreserver.start(context) })
  }

  @Test
  fun telaLeAMidiaEnquantoOIndiceEGravado() {
    var size = 0
    assertTrue(
      finishesWhileHeld(
        lockOf(PreservedAudioStore, "lock"),
        prepare = { PreservedAudioStore.save(context, media("a")) },
      ) {
        size = PreservedAudioStore.getAll(context).size
      },
    )
    assertEquals(1, size)
  }

  @Test
  fun telaLeOHistoricoEnquantoATravaEstaOcupada() {
    var size = 0
    assertTrue(
      finishesWhileHeld(
        lockOf(OtherSideNotificationStore, "lock"),
        prepare = {
          OtherSideNotificationStore.saveIncoming(context, listOf(notice("1", 1_000)))
          OtherSideNotificationStore.getAll(context)
        },
      ) {
        size = OtherSideNotificationStore.getAll(context).size
      },
    )
    assertEquals(1, size)
  }

  @Test
  fun leituraRepetidaReaproveitaAListaEAcompanhaCadaMudanca() {
    OtherSideNotificationStore.saveIncoming(context, listOf(notice("1", 1_000)))
    synchronized(lockOf(OtherSideNotificationStore, "lock")) {
      val first = OtherSideNotificationStore.getAll(context)
      assertSame(first, OtherSideNotificationStore.getAll(context))
    }
    OtherSideNotificationStore.saveIncoming(context, listOf(notice("2", 2_000)))
    assertEquals(listOf("2", "1"), OtherSideNotificationStore.getAll(context).map { it.id })
    OtherSideNotificationStore.updateAudioStatus(context, "2", AudioAttachmentDiagnostics.SAVED)
    assertEquals(
      AudioAttachmentDiagnostics.SAVED,
      OtherSideNotificationStore.getAll(context).first { it.id == "2" }.audioStatus,
    )
    OtherSideNotificationStore.delete(context, "2")
    assertEquals(listOf("1"), OtherSideNotificationStore.getAll(context).map { it.id })
    OtherSideNotificationStore.clear(context)
    assertTrue(OtherSideNotificationStore.getAll(context).isEmpty())
  }

  @Test
  fun copiaDoIndiceAcompanhaCadaMudanca() {
    PreservedAudioStore.saveAll(context, listOf(media("a", "velha"), media("b")))
    assertEquals(2, PreservedAudioStore.getAll(context).size)
    PreservedAudioStore.remapMessageId(context, "velha", "nova")
    assertEquals("nova", PreservedAudioStore.find(context, "a")?.messageId)
    PreservedAudioStore.update(context, media("b", "outra"))
    assertEquals("outra", PreservedAudioStore.find(context, "b")?.messageId)
    PreservedAudioStore.delete(context, "a")
    assertEquals(listOf("b"), PreservedAudioStore.getAll(context).map { it.id })
    PreservedAudioStore.clear(context)
    assertTrue(PreservedAudioStore.getAll(context).isEmpty())
  }
}
