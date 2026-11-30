/**
 * Avisos do próprio WhatsApp sobre envio e download. Não são mensagem de conversa.
 * O histórico guarda o texto; a lista e o teto de 200 não usam essas linhas.
 */

const APP_NAME = /^(?:whatsapp|whatsapp business)$/i;
const PROGRESS =
  /^(?:sending|enviando|downloading|baixando|receiving|recebendo|uploading|transferring|transferindo)(?:\s+\S.*)?$/i;

export function isWhatsAppAppName(value: string | undefined): boolean {
  const name = (value ?? '').trim().replace(/\u00a0/g, ' ');
  return APP_NAME.test(name);
}

export function cleanedProgressText(message: string | undefined): string {
  return (message ?? '')
    .trim()
    .replace(/^[^A-Za-z0-9\u00C0-\u024F]+/, '')
    .replace(/[.…]+$/u, '')
    .trim();
}

export function isWhatsAppProgressText(
  title: string | undefined,
  sender: string | undefined,
  conversation: string | undefined,
  message: string | undefined,
): boolean {
  if (!isWhatsAppAppName(title) && !isWhatsAppAppName(sender) && !isWhatsAppAppName(conversation)) {
    return false;
  }
  return PROGRESS.test(cleanedProgressText(message));
}

export function isWhatsAppProgressNotice(notice: {
  conversation?: string;
  sender?: string;
  message?: string;
  systemProgress?: boolean;
}): boolean {
  if (notice.systemProgress) return true;
  return isWhatsAppProgressText('', notice.sender, notice.conversation, notice.message);
}
