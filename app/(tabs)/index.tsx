import { memo, useCallback, useState } from 'react';
import {
  Alert,
  FlatList,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { StatusBar } from 'expo-status-bar';
import { useRouter } from 'expo-router';
import { SafeAreaView } from 'react-native-safe-area-context';

import { openNotificationSettings, type CapturedNotification } from '@otherside/notification-capture';
import { LinkifiedText } from '@/components/LinkifiedText';
import { useDriveConnected } from '@/hooks/useDriveConnected';
import { useMessageMedia } from '@/hooks/useMessageMedia';
import { useNotificationCapture } from '@/hooks/useNotificationCapture';
import {
  displayNotificationMessage,
  messageMediaKind,
  type LinkableKind,
} from '@/lib/messageMedia';
import { isWhatsAppProgressNotice } from '@/lib/whatsappProgress';
import { formatNotificationTime } from '@/lib/notificationTime';
import { captureStorageText, privacyText } from '@/lib/privacyText';
import {
  normalizeWhatsAppPackage,
  presentWhatsAppAccounts,
  whatsappAccountLabel,
  type WhatsAppAccountId,
} from '@/lib/whatsappAccount';

const colors = {
  navy: '#071527',
  navySoft: '#0D2038',
  surface: '#102944',
  surfaceRaised: '#163453',
  blue: '#4F8CFF',
  blueSoft: '#9BBEFF',
  white: '#F4F7FB',
  muted: '#A8B8CA',
  amber: '#F1B65B',
};

function getAudioStatusLabel(status: string) {
  if (status === 'not_accessible') return 'O aviso aponta um áudio, mas o Android bloqueou o acesso.';
  if (status === 'accessible') return 'O áudio veio no aviso, mas não foi possível copiá-lo.';
  return null;
}

const MEDIA_ACTIONS: Record<Exclude<LinkableKind, 'video'>, { glyph: string; label: string }> = {
  image: { glyph: '▢', label: 'Ver foto' },
  audio: { glyph: '▶', label: 'Ouvir áudio' },
  document: { glyph: '▣', label: 'Abrir documento' },
};

function documentStatusLabel(status: string): string {
  if (status === 'document_not_downloaded') {
    return 'Documento ainda não baixado no WhatsApp. Abra o arquivo no chat — o cartão atualiza sozinho.';
  }
  if (status === 'document_not_found') {
    return 'Não encontrei este documento no aparelho (pasta WhatsApp Documents ou Downloads).';
  }
  if (status === 'not_accessible') {
    return 'O aviso tem um documento, mas não foi possível ler o arquivo.';
  }
  return 'Documento ainda não encontrado no aparelho. Confira a aba Docs e, em Ajustes, a permissão de todos os arquivos.';
}

type MessageCardProps = {
  notification: CapturedNotification;
  linkedMediaId: string | undefined;
  onOpenMedia: (id: string) => void;
};

const MessageCard = memo(function MessageCard({ notification, linkedMediaId, onOpenMedia }: MessageCardProps) {
  const mediaKind = messageMediaKind(notification.message, notification.attachmentKind);
  const actionKind =
    mediaKind && mediaKind !== 'video' ? mediaKind : null;
  const mediaId = actionKind ? linkedMediaId : undefined;
  const audioStatusLabel =
    mediaId || !actionKind ? null : getAudioStatusLabel(notification.audioStatus);
  const body = (
    <>
      <View style={styles.messageHeader}>
        <View style={styles.messageCopy}>
          <Text style={styles.messageConversation}>{notification.conversation}</Text>
          <Text style={styles.messageSender}>{notification.sender}</Text>
        </View>
        <Text style={styles.messageTime}>{formatNotificationTime(notification.receivedAt)}</Text>
      </View>
      <LinkifiedText
        text={displayNotificationMessage(notification.message)}
        style={styles.messageBody}
      />
      {notification.deleted ? (
        <Text style={styles.deletedLabel}>
          {notification.textPreserved === false
            ? 'O WhatsApp só avisou que foi apagada. O texto original não veio na notificação.'
            : 'Apagada no WhatsApp. O texto guardado continua aqui.'}
        </Text>
      ) : null}
      {audioStatusLabel ? (
        <Text style={styles.audioDiagnostic}>{audioStatusLabel}</Text>
      ) : null}
      {actionKind && mediaId ? (
        <View style={styles.mediaAction}>
          <Text style={styles.mediaActionText}>
            {MEDIA_ACTIONS[actionKind].glyph}  {MEDIA_ACTIONS[actionKind].label}
          </Text>
          <Text style={styles.mediaActionArrow}>›</Text>
        </View>
      ) : actionKind === 'document' && notification.audioStatus !== 'saved' ? (
        <Text style={styles.mediaMissing}>{documentStatusLabel(notification.audioStatus)}</Text>
      ) : actionKind === 'image' && !mediaId ? (
        <Text style={styles.mediaMissing}>
          O WhatsApp não informou qual foto é desta mensagem. Se ela já baixou, está na aba Fotos.
        </Text>
      ) : actionKind && notification.audioStatus === 'saved' && !mediaId ? (
        <Text style={styles.mediaMissing}>
          Mídia preservada — abra na aba{' '}
          {actionKind === 'audio' ? 'Áudios' : 'Docs'}.
        </Text>
      ) : actionKind && notification.audioStatus !== 'saved' ? (
        <Text style={styles.mediaMissing}>
          {notification.attachmentKind && notification.attachmentKind !== 'video'
            ? 'Arquivo ainda não ligado a esta mensagem. Confira Áudios / Fotos / Docs e, em Ajustes, as permissões de arquivos e de fotos.'
            : 'Arquivo ainda não encontrado no aparelho (o WhatsApp pode não ter baixado).'}
        </Text>
      ) : actionKind && !mediaId ? (
        <Text style={styles.mediaMissing}>
          Mídia preservada — abra na aba{' '}
          {actionKind === 'audio' ? 'Áudios' : 'Docs'}.
        </Text>
      ) : null}
      <Text style={styles.messageMeta}>
        {whatsappAccountLabel(notification.packageName).toUpperCase()} · PRESERVADA NO APARELHO
      </Text>
    </>
  );
  return (
    <Pressable
      accessibilityRole={mediaId ? 'button' : undefined}
      accessibilityLabel={mediaId && actionKind ? MEDIA_ACTIONS[actionKind].label : undefined}
      disabled={!mediaId}
      onPress={() => {
        if (mediaId) onOpenMedia(mediaId);
      }}
      style={({ pressed }) => [styles.messageCard, pressed && styles.pressed]}>
      {body}
    </Pressable>
  );
});

function MessageSeparator() {
  return <View style={styles.messageSeparator} />;
}

export default function MessagesScreen() {
  const router = useRouter();
  const { mediaByMessage } = useMessageMedia();
  const driveConnected = useDriveConnected();
  const privacy = privacyText('messages', driveConnected);
  const [query, setQuery] = useState('');
  const [accountFilter, setAccountFilter] = useState<'all' | WhatsAppAccountId>('all');
  const { notifications, listenerEnabled, nativeAvailable, refresh } = useNotificationCapture();
  const accounts = presentWhatsAppAccounts(notifications.map((item) => item.packageName));
  const effectiveFilter =
    accountFilter === 'all' || accounts.includes(accountFilter) ? accountFilter : 'all';
  const filteredNotifications = notifications.filter((notification) => {
    if (isWhatsAppProgressNotice(notification)) return false;
    const account = normalizeWhatsAppPackage(notification.packageName);
    if (effectiveFilter !== 'all' && account !== effectiveFilter) return false;
    const searchableText = `${notification.conversation} ${notification.sender} ${notification.message}`.toLowerCase();
    return searchableText.includes(query.trim().toLowerCase());
  });

  const openMedia = useCallback(
    (id: string) => {
      router.push({ pathname: '/media/[id]', params: { id } });
    },
    [router],
  );

  function explainNativeAccess() {
    if (!nativeAvailable) {
      Alert.alert(
        'Build Android necessário',
        'A captura não funciona no Expo Go. Instale o APK de teste do OtherSide para ativar o acesso às notificações.'
      );
      return;
    }

    openNotificationSettings();
    setTimeout(refresh, 700);
  }

  return (
    <SafeAreaView style={styles.safeArea} edges={['top']}>
      <StatusBar style="light" />
      {/* Lista virtualizada: montar os 400 cartões de uma vez congelava a tela ao abrir. */}
      <FlatList
        data={filteredNotifications}
        keyExtractor={(item) => item.id}
        renderItem={({ item }) => (
          <MessageCard
            notification={item}
            linkedMediaId={mediaByMessage.get(item.id)}
            onOpenMedia={openMedia}
          />
        )}
        ItemSeparatorComponent={MessageSeparator}
        initialNumToRender={8}
        contentContainerStyle={styles.content}
        showsVerticalScrollIndicator={false}
        ListHeaderComponent={
          <>
            <View style={styles.header}>
              <View>
                <Text style={styles.eyebrow}>OTHERSIDE</Text>
                <Text style={styles.title}>Mensagens</Text>
              </View>
              <View style={styles.brandMark}>
                <View style={styles.markLineShort} />
                <View style={styles.markLineLong} />
              </View>
            </View>

            <View style={styles.statusPanel}>
              <View style={styles.statusRow}>
                <View style={[styles.statusDot, listenerEnabled && styles.statusDotActive]} />
                <Text style={[styles.statusLabel, listenerEnabled && styles.activeLabel]}>
                  {!nativeAvailable ? 'APK ANDROID NECESSÁRIO' : listenerEnabled ? 'CAPTURA ATIVA' : 'CAPTURA INATIVA'}
                </Text>
              </View>
              <Text style={styles.statusTitle}>
                {!nativeAvailable
                  ? 'A captura será ativada no APK do aparelho.'
                  : listenerEnabled
                    ? 'O OtherSide está preservando novas notificações.'
                    : 'O Android ainda não autorizou o acesso.'}
              </Text>
              <Text style={styles.statusDescription}>
                {!nativeAvailable
                  ? 'O Expo Go não incorpora o serviço nativo. O histórico será lido pelo build Android próprio.'
                  : listenerEnabled
                    ? captureStorageText(driveConnected)
                    : 'A captura será local e começará somente depois da sua autorização explícita.'}
              </Text>
              {!listenerEnabled && (
                <Pressable
                  accessibilityRole="button"
                  onPress={explainNativeAccess}
                  style={({ pressed }) => [styles.primaryButton, pressed && styles.pressed]}>
                  <Text style={styles.primaryButtonText}>
                    {nativeAvailable ? 'Configurar acesso' : 'Como instalar o APK'}
                  </Text>
                  <Text style={styles.primaryButtonArrow}>↗</Text>
                </Pressable>
              )}
            </View>

            <View style={styles.sectionHeader}>
              <Text style={styles.sectionEyebrow}>HISTÓRICO LOCAL · ATÉ 200 POR CONTA</Text>
              <View style={styles.sectionTitleRow}>
                <Text style={styles.sectionTitle}>Mensagens preservadas</Text>
                <Text style={styles.count}>{filteredNotifications.length}</Text>
              </View>
            </View>

            {accounts.length > 1 && (
              <View style={styles.accountRow}>
                <Pressable
                  accessibilityRole="button"
                  onPress={() => setAccountFilter('all')}
                  style={[styles.accountChip, effectiveFilter === 'all' && styles.accountChipActive]}>
                  <Text style={[styles.accountChipText, effectiveFilter === 'all' && styles.accountChipTextActive]}>
                    Todas
                  </Text>
                </Pressable>
                {accounts.map((account) => {
                  const selected = effectiveFilter === account;
                  return (
                    <Pressable
                      key={account}
                      accessibilityRole="button"
                      onPress={() => setAccountFilter(account)}
                      style={[styles.accountChip, selected && styles.accountChipActive]}>
                      <Text style={[styles.accountChipText, selected && styles.accountChipTextActive]}>
                        {whatsappAccountLabel(account)}
                      </Text>
                    </Pressable>
                  );
                })}
              </View>
            )}

            <View style={styles.searchBox}>
              <Text style={styles.searchIcon}>⌕</Text>
              <TextInput
                value={query}
                onChangeText={setQuery}
                placeholder="Buscar mensagens"
                placeholderTextColor={colors.muted}
                style={styles.searchInput}
                returnKeyType="search"
                accessibilityLabel="Buscar mensagens"
              />
            </View>
          </>
        }
        ListEmptyComponent={
          <View style={styles.emptyState}>
            <View style={styles.emptyIcon}>
              <View style={styles.emptyIconLine} />
              <View style={[styles.emptyIconLine, styles.emptyIconLineShort]} />
            </View>
            <Text style={styles.emptyTitle}>
              {query.length > 0 ? 'Nenhum resultado' : 'Ainda não há mensagens'}
            </Text>
            <Text style={styles.emptyDescription}>
              {query.length > 0
                ? `Nada corresponde a “${query}”.`
                : 'Quando uma notificação autorizada chegar, o texto fica aqui. Com o Drive conectado, o backup de mensagens volta sozinho, até 200 por conta.'}
            </Text>
          </View>
        }
        ListFooterComponent={
          <View style={styles.privacyNote}>
            <Text style={styles.privacyLock}>◆</Text>
            <View style={styles.privacyCopy}>
              <Text style={styles.privacyTitle}>{privacy.title}</Text>
              <Text style={styles.privacyDescription}>{privacy.description}</Text>
            </View>
          </View>
        }
      />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: colors.navy,
  },
  content: {
    paddingHorizontal: 22,
    paddingTop: 22,
    paddingBottom: 36,
  },
  header: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginBottom: 26,
  },
  eyebrow: {
    color: colors.blueSoft,
    fontSize: 11,
    fontWeight: '700',
    letterSpacing: 2.4,
    marginBottom: 7,
  },
  title: {
    color: colors.white,
    fontSize: 32,
    fontWeight: '800',
    letterSpacing: -1,
  },
  brandMark: {
    alignItems: 'flex-end',
    gap: 5,
    justifyContent: 'center',
    paddingRight: 4,
  },
  markLineShort: {
    backgroundColor: colors.blue,
    borderRadius: 8,
    height: 6,
    width: 23,
  },
  markLineLong: {
    backgroundColor: colors.blueSoft,
    borderRadius: 8,
    height: 6,
    width: 35,
  },
  statusPanel: {
    backgroundColor: colors.surface,
    borderColor: '#1C3E63',
    borderRadius: 20,
    borderWidth: 1,
    marginBottom: 30,
    padding: 20,
  },
  statusRow: {
    alignItems: 'center',
    flexDirection: 'row',
    gap: 9,
    marginBottom: 14,
  },
  statusDot: {
    backgroundColor: colors.amber,
    borderRadius: 5,
    height: 9,
    width: 9,
  },
  statusDotActive: {
    backgroundColor: '#67E3A3',
  },
  statusLabel: {
    color: colors.amber,
    fontSize: 11,
    fontWeight: '800',
    letterSpacing: 1.5,
  },
  activeLabel: {
    color: '#67E3A3',
  },
  statusTitle: {
    color: colors.white,
    fontSize: 20,
    fontWeight: '700',
    letterSpacing: -0.3,
    lineHeight: 26,
    maxWidth: 310,
  },
  statusDescription: {
    color: colors.muted,
    fontSize: 14,
    lineHeight: 21,
    marginTop: 9,
    maxWidth: 315,
  },
  primaryButton: {
    alignItems: 'center',
    backgroundColor: colors.blue,
    borderRadius: 12,
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginTop: 20,
    minHeight: 52,
    paddingHorizontal: 17,
  },
  primaryButtonText: {
    color: '#061329',
    fontSize: 15,
    fontWeight: '800',
  },
  primaryButtonArrow: {
    color: '#061329',
    fontSize: 22,
    fontWeight: '700',
  },
  pressed: {
    opacity: 0.78,
  },
  sectionHeader: {
    marginBottom: 14,
  },
  sectionEyebrow: {
    color: colors.muted,
    fontSize: 10,
    fontWeight: '800',
    letterSpacing: 1.1,
    marginBottom: 6,
  },
  sectionTitleRow: {
    alignItems: 'center',
    flexDirection: 'row',
    gap: 12,
  },
  sectionTitle: {
    color: colors.white,
    flex: 1,
    fontSize: 21,
    fontWeight: '700',
    letterSpacing: -0.4,
  },
  count: {
    color: colors.blueSoft,
    flexShrink: 0,
    fontSize: 28,
    fontWeight: '700',
    minWidth: 36,
    textAlign: 'right',
  },
  accountRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 14,
  },
  accountChip: {
    backgroundColor: colors.navySoft,
    borderColor: '#173555',
    borderRadius: 20,
    borderWidth: 1,
    minHeight: 36,
    justifyContent: 'center',
    paddingHorizontal: 14,
  },
  accountChipActive: {
    backgroundColor: colors.blue,
    borderColor: colors.blue,
  },
  accountChipText: {
    color: colors.blueSoft,
    fontSize: 13,
    fontWeight: '700',
  },
  accountChipTextActive: {
    color: '#061329',
  },
  searchBox: {
    alignItems: 'center',
    backgroundColor: colors.navySoft,
    borderColor: '#173555',
    borderRadius: 12,
    borderWidth: 1,
    flexDirection: 'row',
    height: 50,
    marginBottom: 14,
    paddingHorizontal: 14,
  },
  searchIcon: {
    color: colors.blueSoft,
    fontSize: 25,
    lineHeight: 25,
    marginRight: 10,
  },
  searchInput: {
    color: colors.white,
    flex: 1,
    fontSize: 14,
  },
  emptyState: {
    alignItems: 'center',
    backgroundColor: colors.navySoft,
    borderColor: '#173555',
    borderRadius: 18,
    borderWidth: 1,
    minHeight: 245,
    justifyContent: 'center',
    padding: 25,
  },
  emptyIcon: {
    alignItems: 'flex-end',
    backgroundColor: colors.surfaceRaised,
    borderColor: '#2A5078',
    borderRadius: 16,
    borderWidth: 1,
    gap: 5,
    justifyContent: 'center',
    marginBottom: 18,
    paddingHorizontal: 15,
    width: 66,
  },
  emptyIconLine: {
    backgroundColor: colors.blue,
    borderRadius: 4,
    height: 5,
    width: 29,
  },
  emptyIconLineShort: {
    backgroundColor: colors.blueSoft,
    width: 19,
  },
  emptyTitle: {
    color: colors.white,
    fontSize: 18,
    fontWeight: '700',
    marginBottom: 8,
  },
  emptyDescription: {
    color: colors.muted,
    fontSize: 13,
    lineHeight: 20,
    maxWidth: 285,
    textAlign: 'center',
  },
  emptyHint: {
    color: colors.blueSoft,
    fontSize: 12,
    marginTop: 13,
  },
  messageSeparator: {
    height: 12,
  },
  messageCard: {
    backgroundColor: colors.navySoft,
    borderColor: '#1D4166',
    borderRadius: 17,
    borderWidth: 1,
    padding: 16,
  },
  messageHeader: {
    alignItems: 'flex-start',
    flexDirection: 'row',
    justifyContent: 'space-between',
  },
  messageCopy: {
    flex: 1,
    paddingRight: 10,
  },
  messageConversation: {
    color: colors.white,
    fontSize: 16,
    fontWeight: '700',
  },
  messageSender: {
    color: colors.blueSoft,
    fontSize: 12,
    marginTop: 3,
  },
  messageTime: {
    color: colors.muted,
    fontSize: 12,
  },
  messageBody: {
    color: colors.white,
    fontSize: 14,
    lineHeight: 21,
    marginTop: 15,
  },
  deletedLabel: {
    color: colors.amber,
    fontSize: 12,
    fontWeight: '700',
    lineHeight: 18,
    marginTop: 10,
  },
  audioDiagnostic: {
    color: colors.amber,
    fontSize: 12,
    fontWeight: '700',
    lineHeight: 18,
    marginTop: 10,
  },
  mediaAction: {
    alignItems: 'center',
    backgroundColor: colors.surfaceRaised,
    borderColor: '#2A5078',
    borderRadius: 12,
    borderWidth: 1,
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginTop: 12,
    minHeight: 44,
    paddingHorizontal: 14,
  },
  mediaActionText: {
    color: colors.blueSoft,
    fontSize: 14,
    fontWeight: '700',
  },
  mediaActionArrow: {
    color: colors.blueSoft,
    fontSize: 22,
    fontWeight: '700',
  },
  mediaMissing: {
    color: colors.muted,
    fontSize: 12,
    lineHeight: 18,
    marginTop: 10,
  },
  messageMeta: {
    color: colors.muted,
    fontSize: 9,
    fontWeight: '800',
    letterSpacing: 1.1,
    marginTop: 15,
  },
  privacyNote: {
    alignItems: 'flex-start',
    flexDirection: 'row',
    marginTop: 22,
    paddingHorizontal: 4,
  },
  privacyLock: {
    color: colors.blue,
    fontSize: 14,
    marginRight: 11,
    marginTop: 2,
  },
  privacyCopy: {
    flex: 1,
  },
  privacyTitle: {
    color: colors.blueSoft,
    fontSize: 13,
    fontWeight: '700',
    marginBottom: 4,
  },
  privacyDescription: {
    color: colors.muted,
    fontSize: 12,
    lineHeight: 18,
  },
});
