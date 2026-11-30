package br.com.otherside.notificationcapture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeImageMatchTest {
  @Test
  fun `foto na janela da mesma conta e aceita`() {
    val at = 1_700_000_000_000L
    assertTrue(
      NoticeImageMatch.acceptsHit(
        hitMoment = at + 30_000L,
        noticeReceivedAt = at,
        sameAccount = true,
      ),
    )
    assertTrue(
      NoticeImageMatch.acceptsHit(
        hitMoment = at - 60_000L,
        noticeReceivedAt = at,
        sameAccount = true,
      ),
    )
  }

  @Test
  fun `conta diferente ou fora da janela e rejeitada`() {
    val at = 1_700_000_000_000L
    assertFalse(
      NoticeImageMatch.acceptsHit(
        hitMoment = at + 30_000L,
        noticeReceivedAt = at,
        sameAccount = false,
      ),
    )
    assertFalse(
      NoticeImageMatch.acceptsHit(
        hitMoment = at + NoticeImageMatch.LATER_AFTER_MS + 1,
        noticeReceivedAt = at,
        sameAccount = true,
      ),
    )
  }

  @Test
  fun `precisa buscar enquanto nao salvou`() {
    val at = 1_700_000_000_000L
    assertTrue(
      NoticeImageMatch.needsLookup(
        AudioAttachmentDiagnostics.NOT_APPLICABLE,
        true,
        at,
        at + 60_000L,
      ),
    )
    assertFalse(
      NoticeImageMatch.needsLookup(
        AudioAttachmentDiagnostics.SAVED,
        true,
        at,
        at + 60_000L,
      ),
    )
    assertFalse(
      NoticeImageMatch.needsLookup(
        AudioAttachmentDiagnostics.NOT_APPLICABLE,
        false,
        at,
        at + 60_000L,
      ),
    )
  }
}
