export type PrivacyTopic = 'messages' | 'audio' | 'photo';

/** O que a tela diz sobre onde ficam os dados. Com o Drive conectado, não é "só neste aparelho". */
export function privacyText(topic: PrivacyTopic, driveConnected: boolean): { title: string; description: string } {
  if (!driveConnected) {
    return {
      title: 'Guardado neste aparelho',
      description:
        topic === 'messages'
          ? 'Sem o Google Drive conectado nos Ajustes, nenhuma mensagem é enviada. O OtherSide não lê o banco privado do WhatsApp.'
          : 'As cópias ficam no armazenamento privado do OtherSide. O envio ao Google Drive só acontece se você conectar sua conta nos Ajustes.',
    };
  }
  const copies = {
    messages: 'O texto das mensagens também vai para a pasta OtherSide do seu Google Drive.',
    audio: 'Os áudios também vão para a pasta OtherSide do seu Google Drive.',
    photo:
      'As fotos também vão para a pasta OtherSide do seu Google Drive. As mais antigas podem ficar só lá e são baixadas quando você abre.',
  }[topic];
  return {
    title: 'Neste aparelho e no seu Google Drive',
    description: `${copies} Para parar novos envios, desconecte a conta nos Ajustes.`,
  };
}

/** Linha do cartão de captura ativa, na tela Mensagens. */
export function captureStorageText(driveConnected: boolean): string {
  return driveConnected
    ? 'Os registros ficam neste aparelho, com cópia no seu Google Drive.'
    : 'Os registros ficam neste aparelho e podem ser apagados pelos ajustes.';
}

/** Selo do cartão de privacidade, em Ajustes. */
export function backupBadgeText(driveConnected: boolean): string {
  return driveConnected ? 'Cópia no seu Google Drive ligada' : 'Drive desconectado: nada é enviado';
}
