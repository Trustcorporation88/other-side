import { useCallback, useEffect, useState } from 'react';
import { Alert, AppState, Pressable, ScrollView, StyleSheet, Switch, Text, View } from 'react-native';
import Constants from 'expo-constants';
import { useFocusEffect } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { SafeAreaView } from 'react-native-safe-area-context';

import {
  buildMediaDiagnosticReport,
  getVideoAccessStatus,
  hasAllFilesAccess,
  openAppSettings,
  openNotificationSettings,
  requestAllFilesAccess,
  requestGalleryAccess,
  shareMediaDiagnosticFile,
  startAudioPreservation,
  type VideoAccessStatus,
} from '@otherside/notification-capture';
import { useNotificationCapture } from '@/hooks/useNotificationCapture';
import { useDriveBackup } from '@/hooks/useDriveBackup';
import { AUDIT_LABEL, percentOnDrive } from '@/lib/backupAudit';
import {
  ensureFolder,
  ensureSubFolder,
  getAccessToken,
  isDriveConnected,
  uploadLocalFile,
} from '@/lib/googleDrive';
import { backupBadgeText } from '@/lib/privacyText';

const colors = {
  navy: '#071527',
  navySoft: '#0D2038',
  surface: '#102944',
  blue: '#4F8CFF',
  blueSoft: '#9BBEFF',
  white: '#F4F7FB',
  muted: '#A8B8CA',
  amber: '#F1B65B',
};

export default function SettingsScreen() {
  const { listenerEnabled, nativeAvailable, refresh } = useNotificationCapture();
  const drive = useDriveBackup();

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
      <ScrollView contentContainerStyle={styles.content} showsVerticalScrollIndicator={false}>
        <Text style={styles.eyebrow}>OTHERSIDE</Text>
        <Text style={styles.title}>Ajustes</Text>
        <Text style={styles.intro}>
          Transparência antes de conveniência. Você controla quando a captura começa e quando os dados deixam de existir.
        </Text>

        <Text style={styles.sectionLabel}>CAPTURA</Text>
        <View style={styles.card}>
          <View style={styles.cardHeader}>
            <View style={styles.cardIcon}>
              <View style={styles.cardIconDot} />
            </View>
            <View style={styles.cardHeaderCopy}>
              <Text style={styles.cardTitle}>Acesso às notificações</Text>
              <Text style={[styles.cardSubtitle, listenerEnabled && styles.cardSubtitleActive]}>
                {!nativeAvailable ? 'APK Android necessário' : listenerEnabled ? 'Captura ativa' : 'Ainda não autorizado'}
              </Text>
            </View>
            <View style={[styles.warningDot, listenerEnabled && styles.activeDot]} />
          </View>
          <Text style={styles.cardDescription}>
            {!nativeAvailable
              ? 'O Expo Go não incorpora o serviço nativo. O APK próprio ativará esta integração no aparelho.'
              : listenerEnabled
                ? 'O OtherSide está observando notificações do WhatsApp e salvando os registros localmente.'
                : 'O Android precisa autorizar a captura antes do primeiro registro. O OtherSide observa apenas os pacotes do WhatsApp definidos no app.'}
          </Text>
          <Pressable
            accessibilityRole="button"
            onPress={explainNativeAccess}
            style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
            <Text style={styles.secondaryButtonText}>
              {nativeAvailable ? 'Abrir ajustes do Android' : 'Como instalar o APK'}
            </Text>
            <Text style={styles.secondaryButtonArrow}>↗</Text>
          </Pressable>
        </View>

        <MediaPermissionsCard nativeAvailable={nativeAvailable} />

        <Text style={styles.sectionLabel}>SUPORTE</Text>
        <DiagnosticCard nativeAvailable={nativeAvailable} driveConnected={drive.connected} />

        <Text style={styles.sectionLabel}>BACKUP</Text>
        <DriveBackupCard drive={drive} />
        <BackupAuditCard drive={drive} />
        <GalleryBackupCard drive={drive} />

        <Text style={styles.sectionLabel}>PRIVACIDADE</Text>
        <View style={styles.privacyCard}>
          <Text style={styles.privacyTitle}>Seus dados, sua conta</Text>
          <Text style={styles.privacyDescription}>
            As mensagens e áudios ficam no armazenamento privado do aparelho. O backup é opcional e vai para o SEU Google Drive, só depois que você conectar sua conta. Não há servidor nosso nem leitura do banco interno do WhatsApp.
          </Text>
          <View style={styles.localOnlyRow}>
            <View style={styles.localOnlyDot} />
            <Text style={styles.localOnlyText}>{backupBadgeText(drive.connected)}</Text>
          </View>
        </View>

        <Text style={styles.sectionLabel}>SOBRE A CAPTURA</Text>
        <View style={styles.limitList}>
          <LimitItem text="Só registra notificações que chegarem depois da autorização." />
          <LimitItem text="Num celular novo, o texto já enviado ao Drive volta para Mensagens (até 200 por conta)." />
          <LimitItem text="Pode não receber conteúdo com prévia oculta ou conversa silenciada." />
          <LimitItem text="Apagar no WhatsApp não apaga o texto que já foi guardado. A mensagem fica marcada como apagada." />
          <LimitItem text="Se a conversa estava aberta na tela, o WhatsApp não envia o texto e não há como recuperar." />
        </View>

        <Text style={styles.version}>
          OtherSide {Constants.expoConfig?.version ?? '1.0.17'} · {nativeAvailable ? 'módulo nativo conectado' : 'aguardando APK Android'}
        </Text>
      </ScrollView>
    </SafeAreaView>
  );
}

function DiagnosticCard({
  nativeAvailable,
  driveConnected,
}: {
  nativeAvailable: boolean;
  driveConnected: boolean;
}) {
  const [busy, setBusy] = useState(false);

  async function shareDiagnostic() {
    if (!nativeAvailable) {
      Alert.alert(
        'Build Android necessário',
        'O Diagnóstico só funciona no APK do OtherSide, não no Expo Go.',
      );
      return;
    }
    if (busy) return;
    setBusy(true);
    try {
      const version = Constants.expoConfig?.version ?? '0';
      const versionCode = Number(Constants.expoConfig?.android?.versionCode ?? 0);
      const report = await buildMediaDiagnosticReport(version, versionCode);
      if (!report?.path) {
        Alert.alert('Diagnóstico indisponível', 'Não foi possível montar o relatório neste aparelho.');
        return;
      }

      let driveMessage = 'Drive: não conectado (só o compartilhar do Android).';
      if (driveConnected && isDriveConnected()) {
        const token = await getAccessToken();
        if (!token) {
          driveMessage = 'Drive: falha ao obter token.';
        } else {
          const rootId = await ensureFolder(token);
          const folderId = rootId ? await ensureSubFolder(token, rootId, 'Diagnóstico') : null;
          if (!folderId) {
            driveMessage = 'Drive: não criou a pasta OtherSide/Diagnóstico.';
          } else {
            const fileName = report.path.split('/').pop() || 'otherside-diagnostico.txt';
            const driveId = await uploadLocalFile(token, {
              fileUri: report.uri,
              name: fileName,
              mimeType: 'text/plain',
              folderId,
              appId: `diagnostic:${fileName}`,
            });
            driveMessage = driveId
              ? 'Drive: enviado para OtherSide/Diagnóstico.'
              : 'Drive: falha no envio do arquivo.';
          }
        }
      }

      const shared = shareMediaDiagnosticFile(report.path);
      const completeness = report.complete
        ? `Completo (${report.sections} seções, ${report.bytes} bytes).`
        : `Incompleto ou com erro (${report.sections} seções, ${report.errors} erros, ${report.bytes} bytes). Confira se o texto termina com "== FIM ==".`;

      Alert.alert(
        shared ? 'Diagnóstico pronto' : 'Arquivo gerado',
        [
          completeness,
          driveMessage,
          shared
            ? 'Escolha WhatsApp, e-mail ou outra app no compartilhar (anexo .txt).'
            : 'Não abriu o compartilhar. O arquivo ficou no cache do app; tente de novo ou use o Drive.',
        ].join('\n\n'),
      );
    } catch (_error) {
      Alert.alert('Falha ao gerar', 'Tente de novo em alguns segundos.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <View style={styles.card}>
      <View style={styles.cardHeader}>
        <View style={styles.cardIcon}>
          <View style={styles.cardIconDot} />
        </View>
        <View style={styles.cardHeaderCopy}>
          <Text style={styles.cardTitle}>Diagnóstico</Text>
          <Text style={styles.cardSubtitle}>Arquivo .txt + Drive</Text>
        </View>
      </View>
      <Text style={styles.cardDescription}>
        Gera um arquivo com versão, permissões, pastas do WhatsApp, MediaStore, avisos e estado da
        captura — sem mensagens completas, telefones ou tokens. Compartilha como anexo e, se o Drive
        estiver conectado, envia para OtherSide/Diagnóstico.
      </Text>
      <Pressable
        accessibilityRole="button"
        disabled={busy}
        onPress={() => void shareDiagnostic()}
        style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed, busy && styles.pressed]}>
        <Text style={styles.secondaryButtonText}>
          {busy ? 'Montando relatório…' : 'Gerar e compartilhar'}
        </Text>
        <Text style={styles.secondaryButtonArrow}>↗</Text>
      </Pressable>
    </View>
  );
}

function DriveBackupCard({ drive }: { drive: ReturnType<typeof useDriveBackup> }) {
  const {
    available,
    connected,
    email,
    uploaded,
    pending,
    syncing,
    progress,
    busy,
    connect,
    disconnect,
    sync,
  } = drive;

  async function handleConnect() {
    if (!available) {
      Alert.alert(
        'Build Android necessário',
        'O backup no Google Drive funciona apenas no APK do OtherSide, não no Expo Go.',
      );
      return;
    }
    const ok = await connect();
    if (!ok) {
      Alert.alert('Não conectado', 'O login do Google não foi concluído. Tente de novo.');
    }
  }

  function handleDisconnect() {
    Alert.alert(
      'Desconectar o Google Drive',
      'O OtherSide para de enviar novos arquivos. O que já subiu continua no seu Drive.',
      [
        { text: 'Cancelar', style: 'cancel' },
        { text: 'Desconectar', style: 'destructive', onPress: () => void disconnect() },
      ],
    );
  }

  return (
    <View style={styles.card}>
      <View style={styles.cardHeader}>
        <View style={styles.cardIcon}>
          <View style={styles.cardIconDot} />
        </View>
        <View style={styles.cardHeaderCopy}>
          <Text style={styles.cardTitle}>Backup no Google Drive</Text>
          <Text style={[styles.cardSubtitle, connected && styles.cardSubtitleActive]}>
            {!available ? 'APK Android necessário' : connected ? (email ?? 'Conectado') : 'Não conectado'}
          </Text>
        </View>
        <View style={[styles.warningDot, connected && styles.activeDot]} />
      </View>
      <Text style={styles.cardDescription}>
        {!available
          ? 'Disponível no APK do OtherSide. Conecte sua conta para enviar áudios, fotos e mensagens ao seu Google Drive.'
          : connected
            ? syncing && progress
              ? `Enviando para o seu Drive… ${progress.done} de ${progress.total}.`
              : `Áudios, fotos, documentos e mensagens vão para a pasta "OtherSide" no seu Drive. ${uploaded} no Drive · ${pending} pendente${pending === 1 ? '' : 's'}.`
            : 'Conecte sua conta do Google para guardar os áudios, fotos e mensagens no seu próprio Drive (pasta "OtherSide"). Só o app acessa esses arquivos.'}
      </Text>

      {connected ? (
        <>
          <Pressable
            accessibilityRole="button"
            disabled={syncing}
            onPress={() => void sync()}
            style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
            <Text style={styles.secondaryButtonText}>
              {syncing
                ? progress
                  ? `Enviando ${progress.done}/${progress.total}…`
                  : 'Enviando…'
                : 'Sincronizar agora'}
            </Text>
            <Text style={styles.secondaryButtonArrow}>↑</Text>
          </Pressable>
          <Pressable
            accessibilityRole="button"
            disabled={busy}
            onPress={handleDisconnect}
            style={({ pressed }) => [styles.linkButton, pressed && styles.pressed]}>
            <Text style={styles.linkButtonText}>Desconectar</Text>
          </Pressable>
        </>
      ) : (
        <Pressable
          accessibilityRole="button"
          disabled={busy}
          onPress={handleConnect}
          style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
          <Text style={styles.secondaryButtonText}>
            {busy ? 'Conectando…' : available ? 'Conectar Google Drive' : 'Como instalar o APK'}
          </Text>
          <Text style={styles.secondaryButtonArrow}>↗</Text>
        </Pressable>
      )}
    </View>
  );
}

const MONTHS = ['jan', 'fev', 'mar', 'abr', 'mai', 'jun', 'jul', 'ago', 'set', 'out', 'nov', 'dez'];

function monthLabel(monthKey: string): string {
  const [year, month] = monthKey.split('-');
  const name = MONTHS[Number(month) - 1];
  return name ? `${name}/${year}` : monthKey;
}

function BackupAuditCard({ drive }: { drive: ReturnType<typeof useDriveBackup> }) {
  const { available, connected, audit, auditing, runAudit, sendMissing, syncing, progress } = drive;
  if (!available || !connected) return null;

  const missing = audit?.categories.reduce((sum, category) => sum + category.missing, 0) ?? 0;
  const messagesOk = !audit || audit.messages.local === 0 || audit.messages.upToDate;
  const allDone = Boolean(audit) && missing === 0 && messagesOk;

  async function handleAudit() {
    const result = await runAudit();
    if (!result) {
      Alert.alert('Não deu para verificar', 'Confira a internet e se o Google Drive continua conectado.');
    }
  }

  return (
    <View style={[styles.card, styles.galleryCard]}>
      <View style={styles.cardHeader}>
        <View style={styles.cardIcon}>
          <View style={styles.cardIconDot} />
        </View>
        <View style={styles.cardHeaderCopy}>
          <Text style={styles.cardTitle}>Verificar backup</Text>
          <Text style={[styles.cardSubtitle, allDone && styles.cardSubtitleActive]}>
            {!audit
              ? 'Ainda não verificado'
              : allDone
                ? '100% no Drive'
                : `${missing} arquivo${missing === 1 ? '' : 's'} faltando`}
          </Text>
        </View>
      </View>
      <Text style={styles.cardDescription}>
        Confere arquivo por arquivo o que está no celular contra o que já está no seu Drive. Só dá para conferir o que ainda existe no aparelho: o que o WhatsApp ou o celular apagou antes do OtherSide copiar não volta.
      </Text>

      {audit && (
        <View style={styles.auditList}>
          {audit.categories.map((category) => {
            const percent = percentOnDrive(category.onDrive, category.total);
            return (
              <View key={category.category} style={styles.auditItem}>
                <View style={styles.auditRow}>
                  <Text style={styles.auditLabel}>{AUDIT_LABEL[category.category]}</Text>
                  <Text style={[styles.auditValue, category.missing === 0 && styles.auditValueOk]}>
                    {percent}%
                  </Text>
                </View>
                <Text style={styles.auditDetail}>
                  {category.onDrive} de {category.total} no Drive
                  {category.missing > 0 ? ` · faltam ${category.missing}` : ''}
                </Text>
                {category.gaps.length > 0 && (
                  <Text style={styles.auditGaps}>
                    {category.gaps
                      .slice(0, 6)
                      .map((gap) => `${monthLabel(gap.monthKey)}: ${gap.missing}`)
                      .join(' · ')}
                    {category.gaps.length > 6 ? ` · +${category.gaps.length - 6} meses` : ''}
                  </Text>
                )}
              </View>
            );
          })}
          <View style={styles.auditItem}>
            <View style={styles.auditRow}>
              <Text style={styles.auditLabel}>Mensagens (texto)</Text>
              <Text style={[styles.auditValue, messagesOk && styles.auditValueOk]}>
                {messagesOk ? '100%' : 'pendente'}
              </Text>
            </View>
            <Text style={styles.auditDetail}>
              {audit.messages.local} guardada{audit.messages.local === 1 ? '' : 's'} no aparelho
              {audit.messages.local > 0 ? (audit.messages.upToDate ? ' · cópia em dia no Drive' : ' · cópia no Drive desatualizada') : ''}
              . Só entram as que chegaram como notificação, até 200 por conta.
            </Text>
          </View>
          {audit.gallery !== 'ok' && (
            <Text style={styles.toggleHint}>
              {audit.gallery === 'disabled'
                ? 'Galeria da câmera não conferida: o backup da galeria está desligado.'
                : 'Galeria da câmera não conferida: falta a permissão de fotos e vídeos.'}
            </Text>
          )}
          {audit.waitingWifi && (
            <Text style={styles.toggleHint}>Sem Wi-Fi agora: vídeos e galeria só sobem no Wi-Fi.</Text>
          )}
          {!audit.driveListComplete && (
            <Text style={styles.toggleHint}>
              O Drive não respondeu a lista inteira. Parte do “no Drive” veio do registro do app; verifique de novo depois.
            </Text>
          )}
        </View>
      )}

      <Pressable
        accessibilityRole="button"
        disabled={auditing || syncing}
        onPress={() => void handleAudit()}
        style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
        <Text style={styles.secondaryButtonText}>{auditing ? 'Verificando…' : 'Verificar agora'}</Text>
        <Text style={styles.secondaryButtonArrow}>✓</Text>
      </Pressable>
      {audit && !allDone && (
        <Pressable
          accessibilityRole="button"
          disabled={auditing || syncing}
          onPress={() => void sendMissing()}
          style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
          <Text style={styles.secondaryButtonText}>
            {syncing ? (progress ? `Enviando ${progress.done}/${progress.total}…` : 'Enviando…') : 'Enviar o que falta'}
          </Text>
          <Text style={styles.secondaryButtonArrow}>↑</Text>
        </Pressable>
      )}
    </View>
  );
}

function GalleryBackupCard({ drive }: { drive: ReturnType<typeof useDriveBackup> }) {
  const {
    available,
    connected,
    syncing,
    progress,
    settings,
    galleryAccess,
    gallerySkipped,
    backfill,
    requestGalleryPermission,
    setGalleryEnabled,
    setIncludeWhatsAppImages,
    setWifiOnly,
    setRequireCharging,
    setOffloadCamera,
  } = drive;

  function handleOffloadToggle(value: boolean) {
    if (!value) {
      setOffloadCamera(false);
      return;
    }
    Alert.alert(
      'Liberar espaço no celular?',
      'Quando uma foto da câmera estiver CONFIRMADA no seu Drive, o OtherSide apaga ela do celular — mantendo sempre as 100 mais recentes para acesso rápido. As fotos continuam no seu Drive. Nada que ainda não esteja no Drive é apagado, e vídeos nunca são apagados.',
      [
        { text: 'Cancelar', style: 'cancel' },
        { text: 'Ativar', style: 'destructive', onPress: () => setOffloadCamera(true) },
      ],
    );
  }

  async function handleBackfill() {
    if (!available || !connected) {
      Alert.alert('Conecte o Drive', 'O backup da galeria usa a mesma pasta OtherSide do Google Drive.');
      return;
    }
    if (!settings.galleryEnabled) {
      Alert.alert('Backup da galeria desligado', 'Ligue “Câmera (DCIM/Camera)” para enviar as fotos.');
      return;
    }
    if (!galleryAccess) {
      const granted = await requestGalleryPermission();
      if (!granted) {
        Alert.alert(
          'Sem acesso às fotos',
          'O Android precisa da permissão de fotos e vídeos. No Android 14 dá para escolher só algumas; o app envia só essas.',
        );
        return;
      }
    }
    const result = await backfill();
    if (!result) return;
    if (result.gallerySkipped === 'wifi') {
      Alert.alert('Aguardando Wi-Fi', 'O backup da galeria está em “somente Wi-Fi”. Conecte uma rede Wi-Fi ou desligue essa opção.');
      return;
    }
    if (result.gallerySkipped === 'charging') {
      Alert.alert('Aguardando carregador', 'O backup da galeria está marcado para rodar só carregando.');
    }
  }

  const status = !available
    ? 'APK Android necessário'
    : !connected
      ? 'Conecte o Drive acima'
      : !settings.galleryEnabled
        ? 'Desligado'
        : !galleryAccess
          ? 'Permissão de fotos pendente'
          : gallerySkipped === 'wifi'
            ? 'Aguardando Wi-Fi'
            : gallerySkipped === 'charging'
              ? 'Aguardando carregador'
              : 'Ativo';

  return (
    <View style={[styles.card, styles.galleryCard]}>
      <View style={styles.cardHeader}>
        <View style={styles.cardIcon}>
          <View style={styles.cardIconDot} />
        </View>
        <View style={styles.cardHeaderCopy}>
          <Text style={styles.cardTitle}>Backup da galeria</Text>
          <Text style={[styles.cardSubtitle, connected && settings.galleryEnabled && galleryAccess && styles.cardSubtitleActive]}>
            {status}
          </Text>
        </View>
      </View>
      <Text style={styles.cardDescription}>
        Fotos e vídeos da câmera vão para OtherSide/Galeria/AAAA-MM. Áudios, fotos e documentos do WhatsApp ficam em OtherSide/WhatsApp/AAAA-MM. Vídeos baixados no WhatsApp/Business sobem em segundo plano para OtherSide/Vídeos (sem cópia no app). O que já está no Drive, com o mesmo nome e tamanho, não é enviado de novo.
      </Text>

      <SettingToggle
        label="Câmera (DCIM/Camera)"
        value={settings.galleryEnabled}
        disabled={!available}
        onChange={(value) => {
          setGalleryEnabled(value);
          if (value && !galleryAccess) void requestGalleryPermission();
        }}
      />
      <SettingToggle
        label="Imagens do WhatsApp na pasta Fotos"
        value={settings.includeWhatsAppImages}
        disabled={!available || !settings.galleryEnabled}
        onChange={setIncludeWhatsAppImages}
      />
      <SettingToggle
        label="Galeria e vídeos do WhatsApp só no Wi-Fi"
        value={settings.wifiOnly}
        disabled={!available}
        onChange={setWifiOnly}
      />
      <SettingToggle
        label="Galeria só carregando"
        value={settings.requireCharging}
        disabled={!available || !settings.galleryEnabled}
        onChange={setRequireCharging}
      />
      <SettingToggle
        label="Liberar espaço: manter só 100 fotos no celular"
        value={settings.offloadCameraEnabled}
        disabled={!available || !settings.galleryEnabled}
        onChange={handleOffloadToggle}
      />
      <Text style={styles.toggleHint}>
        Apaga do celular as fotos da câmera além das 100 mais recentes, só depois de confirmadas no seu Drive. As fotos ficam no Drive; vídeos nunca são apagados.
      </Text>

      {connected && settings.galleryEnabled && !galleryAccess && (
        <Pressable
          accessibilityRole="button"
          onPress={() => void requestGalleryPermission()}
          style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
          <Text style={styles.secondaryButtonText}>Permitir fotos e vídeos</Text>
          <Text style={styles.secondaryButtonArrow}>↗</Text>
        </Pressable>
      )}

      <Pressable
        accessibilityRole="button"
        disabled={!available || !connected || syncing || !settings.galleryEnabled}
        onPress={() => void handleBackfill()}
        style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
        <Text style={styles.secondaryButtonText}>
          {syncing && progress ? `Enviando fotos ${progress.done}/${progress.total}…` : 'Enviar fotos existentes agora'}
        </Text>
        <Text style={styles.secondaryButtonArrow}>↑</Text>
      </Pressable>
    </View>
  );
}

function SettingToggle({
  label,
  value,
  disabled,
  onChange,
}: {
  label: string;
  value: boolean;
  disabled?: boolean;
  onChange: (value: boolean) => void;
}) {
  return (
    <View style={styles.toggleRow}>
      <Text style={[styles.toggleLabel, disabled && styles.toggleLabelDisabled]}>{label}</Text>
      <Switch
        accessibilityRole="switch"
        accessibilityLabel={label}
        value={value}
        disabled={disabled}
        onValueChange={onChange}
        trackColor={{ false: '#1C3E63', true: '#2F6FE0' }}
        thumbColor={value ? '#F4F7FB' : '#A8B8CA'}
      />
    </View>
  );
}

function LimitItem({ text }: { text: string }) {
  return (
    <View style={styles.limitItem}>
      <Text style={styles.limitBullet}>•</Text>
      <Text style={styles.limitText}>{text}</Text>
    </View>
  );
}

function MediaPermissionsCard({ nativeAvailable }: { nativeAvailable: boolean }) {
  const [allFiles, setAllFiles] = useState(false);
  const [photoAccess, setPhotoAccess] = useState<VideoAccessStatus>('none');

  const refreshPermissions = useCallback(() => {
    if (!nativeAvailable) {
      setAllFiles(false);
      setPhotoAccess('none');
      return;
    }
    setAllFiles(hasAllFilesAccess());
    setPhotoAccess(getVideoAccessStatus());
  }, [nativeAvailable]);

  useFocusEffect(
    useCallback(() => {
      refreshPermissions();
    }, [refreshPermissions]),
  );

  useEffect(() => {
    refreshPermissions();
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') refreshPermissions();
    });
    return () => sub.remove();
  }, [refreshPermissions]);

  const ready = allFiles && photoAccess === 'full';
  const subtitle = !nativeAvailable
    ? 'APK Android necessário'
    : ready
      ? 'Arquivos, fotos e áudios liberados'
      : !allFiles
        ? 'Falta “Acesso a todos os arquivos”'
        : photoAccess === 'partial'
          ? 'Fotos em acesso parcial — mude para Permitir tudo'
          : 'Falta permissão de fotos';

  async function handlePhotoAccess() {
    if (!nativeAvailable) return;
    if (photoAccess === 'partial') {
      openAppSettings();
    } else {
      await requestGalleryAccess();
      startAudioPreservation();
    }
    setTimeout(refreshPermissions, 700);
  }

  return (
    <View style={[styles.card, styles.cardSpaced]}>
      <View style={styles.cardHeader}>
        <View style={styles.cardIcon}>
          <View style={styles.cardIconDot} />
        </View>
        <View style={styles.cardHeaderCopy}>
          <Text style={styles.cardTitle}>Acesso a fotos, áudios e documentos</Text>
          <Text style={[styles.cardSubtitle, ready && styles.cardSubtitleActive]}>{subtitle}</Text>
        </View>
        <View style={[styles.warningDot, ready && styles.activeDot]} />
      </View>
      <Text style={styles.cardDescription}>
        Fotos e áudios que vêm no aviso são copiados na hora. Para notas de voz e documentos nas
        pastas do WhatsApp (e o botão de abrir nos cartões), o Android pede “Acesso a todos os
        arquivos” e “Permitir tudo” em Fotos — não escolha só algumas fotos.
      </Text>
      {nativeAvailable && !allFiles && (
        <Pressable
          accessibilityRole="button"
          onPress={() => {
            requestAllFilesAccess();
            setTimeout(refreshPermissions, 700);
          }}
          style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
          <Text style={styles.secondaryButtonText}>Autorizar acesso a todos os arquivos</Text>
          <Text style={styles.secondaryButtonArrow}>↗</Text>
        </Pressable>
      )}
      {nativeAvailable && photoAccess !== 'full' && (
        <Pressable
          accessibilityRole="button"
          onPress={() => void handlePhotoAccess()}
          style={({ pressed }) => [styles.secondaryButton, pressed && styles.pressed]}>
          <Text style={styles.secondaryButtonText}>
            {photoAccess === 'partial' ? 'Abrir permissões (escolher Permitir tudo)' : 'Permitir fotos'}
          </Text>
          <Text style={styles.secondaryButtonArrow}>↗</Text>
        </Pressable>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    backgroundColor: colors.navy,
    flex: 1,
  },
  content: {
    paddingBottom: 38,
    paddingHorizontal: 22,
    paddingTop: 26,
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
  intro: {
    color: colors.muted,
    fontSize: 14,
    lineHeight: 21,
    marginTop: 12,
    maxWidth: 330,
  },
  sectionLabel: {
    color: colors.muted,
    fontSize: 10,
    fontWeight: '800',
    letterSpacing: 1.6,
    marginBottom: 11,
    marginTop: 30,
  },
  card: {
    backgroundColor: colors.surface,
    borderColor: '#1C3E63',
    borderRadius: 18,
    borderWidth: 1,
    padding: 18,
  },
  cardSpaced: {
    marginTop: 14,
  },
  galleryCard: {
    marginTop: 14,
  },
  toggleRow: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginTop: 14,
    gap: 12,
  },
  toggleLabel: {
    color: colors.white,
    flex: 1,
    fontSize: 14,
    fontWeight: '600',
  },
  toggleLabelDisabled: {
    color: '#6F849C',
  },
  toggleHint: {
    color: colors.muted,
    fontSize: 12,
    lineHeight: 18,
    marginTop: 8,
  },
  cardHeader: {
    alignItems: 'center',
    flexDirection: 'row',
  },
  cardIcon: {
    alignItems: 'center',
    backgroundColor: '#1B3A60',
    borderRadius: 12,
    height: 42,
    justifyContent: 'center',
    marginRight: 12,
    width: 42,
  },
  cardIconDot: {
    backgroundColor: colors.blue,
    borderRadius: 5,
    height: 10,
    width: 10,
  },
  cardHeaderCopy: {
    flex: 1,
  },
  cardTitle: {
    color: colors.white,
    fontSize: 16,
    fontWeight: '700',
    marginBottom: 4,
  },
  cardSubtitle: {
    color: colors.amber,
    fontSize: 12,
    fontWeight: '700',
  },
  cardSubtitleActive: {
    color: '#67E3A3',
  },
  warningDot: {
    backgroundColor: colors.amber,
    borderRadius: 5,
    height: 9,
    width: 9,
  },
  activeDot: {
    backgroundColor: '#67E3A3',
  },
  cardDescription: {
    color: colors.muted,
    fontSize: 13,
    lineHeight: 20,
    marginTop: 16,
  },
  secondaryButton: {
    alignItems: 'center',
    borderColor: colors.blue,
    borderRadius: 11,
    borderWidth: 1,
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginTop: 17,
    minHeight: 49,
    paddingHorizontal: 15,
  },
  secondaryButtonText: {
    color: colors.blueSoft,
    fontSize: 14,
    fontWeight: '700',
  },
  secondaryButtonArrow: {
    color: colors.blue,
    fontSize: 20,
  },
  linkButton: {
    alignItems: 'center',
    marginTop: 12,
    paddingVertical: 8,
  },
  linkButtonText: {
    color: colors.muted,
    fontSize: 13,
    fontWeight: '700',
  },
  pressed: {
    opacity: 0.72,
  },
  auditList: {
    marginTop: 14,
  },
  auditItem: {
    borderTopColor: '#1C3E63',
    borderTopWidth: 1,
    paddingVertical: 10,
  },
  auditRow: {
    alignItems: 'center',
    flexDirection: 'row',
    justifyContent: 'space-between',
    gap: 12,
  },
  auditLabel: {
    color: colors.white,
    flex: 1,
    fontSize: 14,
    fontWeight: '700',
  },
  auditValue: {
    color: colors.amber,
    flexShrink: 0,
    fontSize: 14,
    fontWeight: '800',
    minWidth: 44,
    textAlign: 'right',
  },
  auditValueOk: {
    color: '#67E3A3',
  },
  auditDetail: {
    color: colors.muted,
    fontSize: 12,
    lineHeight: 18,
    marginTop: 3,
  },
  auditGaps: {
    color: colors.amber,
    fontSize: 12,
    lineHeight: 18,
    marginTop: 3,
  },
  privacyCard: {
    backgroundColor: colors.navySoft,
    borderColor: '#173555',
    borderRadius: 18,
    borderWidth: 1,
    padding: 18,
  },
  privacyTitle: {
    color: colors.white,
    fontSize: 17,
    fontWeight: '700',
    marginBottom: 9,
  },
  privacyDescription: {
    color: colors.muted,
    fontSize: 13,
    lineHeight: 20,
  },
  localOnlyRow: {
    alignItems: 'center',
    flexDirection: 'row',
    marginTop: 16,
  },
  localOnlyDot: {
    backgroundColor: colors.blue,
    borderRadius: 4,
    height: 8,
    marginRight: 8,
    width: 8,
  },
  localOnlyText: {
    color: colors.blueSoft,
    fontSize: 12,
    fontWeight: '700',
  },
  limitList: {
    gap: 12,
  },
  limitItem: {
    alignItems: 'flex-start',
    flexDirection: 'row',
    paddingRight: 8,
  },
  limitBullet: {
    color: colors.blue,
    fontSize: 18,
    lineHeight: 19,
    marginRight: 9,
  },
  limitText: {
    color: colors.muted,
    flex: 1,
    fontSize: 13,
    lineHeight: 19,
  },
  version: {
    color: '#6F849C',
    fontSize: 11,
    marginTop: 34,
    textAlign: 'center',
  },
});
