package br.com.otherside.notificationcapture

/**
 * Mescla cartões que só diferem pelo contador "(N mensagens)" no título do grupo.
 */
internal object GroupUnreadConversation {
  fun normalize(notice: CapturedNotification): CapturedNotification =
    notice.copy(conversation = NotificationContent.stableConversationTitle(notice.conversation))

  fun dedupKey(notice: CapturedNotification): String = NotificationFingerprint.dedupKey(
    packageName = notice.packageName,
    conversation = notice.conversation,
    sender = notice.sender,
    message = notice.message,
    receivedAt = notice.receivedAt,
  )

  internal fun hadUnreadCountSuffix(raw: String): Boolean =
    raw.trim() != NotificationContent.stableConversationTitle(raw)

  /** Só funde cópias cujo título diferiu pelo "(N mensagens)" do WhatsApp. */
  fun shouldMergeUnreadSuffixDuplicate(
    left: CapturedNotification,
    right: CapturedNotification,
  ): Boolean {
    if (left.packageName != right.packageName) return false
    if (left.receivedAt != right.receivedAt) return false
    if (left.sender.trim() != right.sender.trim()) return false
    if (left.message != right.message) return false
    if (dedupKey(left) != dedupKey(right)) return false
    if (left.id == right.id) return false
    if (hadUnreadCountSuffix(left.conversation) || hadUnreadCountSuffix(right.conversation)) {
      return true
    }
    val stable = NotificationContent.stableConversationTitle(left.conversation)
    return stable == NotificationContent.stableConversationTitle(right.conversation) &&
      left.conversation.trim() == stable && right.conversation.trim() == stable
  }

  fun preferPrimary(left: CapturedNotification, right: CapturedNotification): CapturedNotification {
    if (left.audioStatus == AudioAttachmentDiagnostics.SAVED &&
      right.audioStatus != AudioAttachmentDiagnostics.SAVED
    ) {
      return left
    }
    if (right.audioStatus == AudioAttachmentDiagnostics.SAVED &&
      left.audioStatus != AudioAttachmentDiagnostics.SAVED
    ) {
      return right
    }
    if (left.attachmentKind.isNotBlank() && right.attachmentKind.isBlank()) return left
    if (right.attachmentKind.isNotBlank() && left.attachmentKind.isBlank()) return right
    return left
  }

  fun mergePair(
    primary: CapturedNotification,
    secondary: CapturedNotification,
  ): CapturedNotification {
    val preferred = preferPrimary(primary, secondary)
    val other = if (preferred.id == primary.id) secondary else primary
    return CapturedMessageLog.preserveStoredMessage(preferred, other).copy(
      id = preferred.id,
      conversation = NotificationContent.stableConversationTitle(preferred.conversation),
    )
  }
}