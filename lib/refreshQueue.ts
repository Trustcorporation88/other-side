export type RefreshQueue = { request: () => void; cancel: () => void };

type Options = {
  /** Espera mínima: junta avisos que chegam em sequência. */
  minDelayMs?: number;
  /** Teto da espera, para a tela não ficar parada no tempo durante uma rajada longa. */
  maxDelayMs?: number;
  now?: () => number;
};

/**
 * Junta pedidos seguidos de atualização num só. Quanto mais cara a última atualização, maior
 * a pausa até a próxima. Se a tela já estava parada, a pausa já passou e a mensagem nova aparece
 * na hora. Numa varredura com centenas de arquivos a thread do JS continua livre para o toque.
 */
export function createRefreshQueue(run: () => void, options: Options = {}): RefreshQueue {
  const { minDelayMs = 250, maxDelayMs = 5_000, now = Date.now } = options;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let restUntil = 0;

  return {
    request() {
      if (timer) return;
      const delay = Math.min(maxDelayMs, Math.max(minDelayMs, restUntil - now()));
      timer = setTimeout(() => {
        timer = null;
        const startedAt = now();
        try {
          run();
        } finally {
          const endedAt = now();
          restUntil = endedAt + (endedAt - startedAt) * 4;
        }
      }, delay);
    },
    cancel() {
      if (timer) clearTimeout(timer);
      timer = null;
    },
  };
}
