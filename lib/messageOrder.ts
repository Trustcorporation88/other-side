export function newestFirst<T extends { receivedAt: number }>(items: readonly T[]): T[] {
  return [...items].sort((left, right) => right.receivedAt - left.receivedAt);
}
