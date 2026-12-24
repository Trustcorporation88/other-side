import { useFocusEffect } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { AppState } from 'react-native';

import { isDriveConnected } from '@/lib/googleDrive';

/** Estado da conta do Drive, relido ao voltar para a tela (a conexão muda em Ajustes). */
export function useDriveConnected(): boolean {
  const [connected, setConnected] = useState(false);
  const refresh = useCallback(() => setConnected(isDriveConnected()), []);

  useFocusEffect(refresh);

  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') refresh();
    });
    return () => subscription.remove();
  }, [refresh]);

  return connected;
}
