import type { CapturedNotification } from '@otherside/notification-capture';

/** Junta histórico ativo e fila de overflow sem perder ids distintos. */
export function mergeMessagesForDriveUpload(
  active: readonly CapturedNotification[],
  overflow: readonly CapturedNotification[],
): CapturedNotification[] {
  const byId = new Map<string, CapturedNotification>();
  for (const notice of [...active, ...overflow]) {
    const current = byId.get(notice.id);
    if (!current || notice.receivedAt > current.receivedAt) {
      byId.set(notice.id, notice);
    }
  }
  return [...byId.values()].sort((left, right) => right.receivedAt - left.receivedAt);
}