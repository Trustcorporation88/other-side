import { AppState } from 'react-native';
import { useCallback, useEffect, useMemo, useState } from 'react';

import {
  addAudioPreservedListener,
  deletePreservedAudio,
  getPreservedAudios,
  hasAllFilesAccess,
  isAudioPreservationSupported,
  isNativeAvailable,
  requestAllFilesAccess,
  startAudioPreservation,
  type PreservedAudio,
} from '@otherside/notification-capture';
import { createRefreshQueue } from '@/lib/refreshQueue';

type MediaKind = 'audio' | 'image' | 'video';

export function usePreservedMedia(kind: MediaKind | readonly MediaKind[]) {
  const [allItems, setAllItems] = useState<PreservedAudio[]>([]);
  const [hasAccess, setHasAccess] = useState(false);
  const supported = isNativeAvailable && isAudioPreservationSupported();
  const kindKey = typeof kind === 'string' ? kind : kind.join(',');

  const refresh = useCallback(() => {
    if (!isNativeAvailable) {
      setAllItems([]);
      setHasAccess(false);
      return;
    }
    setHasAccess(hasAllFilesAccess());
    // Mídias já preservadas no app (avisos ou MediaStore) continuam visíveis mesmo sem acesso total.
    setAllItems(getPreservedAudios());
  }, []);

  const items = useMemo(() => {
    const allowed = new Set(kindKey.split(','));
    return allItems.filter((item) => allowed.has(item.kind));
  }, [allItems, kindKey]);

  const requestAccess = useCallback(() => {
    requestAllFilesAccess();
  }, []);

  const remove = useCallback((id: string) => {
    deletePreservedAudio(id);
    setAllItems((current) => current.filter((item) => item.id !== id));
  }, []);

  const clearAll = useCallback(() => {
    const allowed = new Set(kindKey.split(','));
    const toDelete = allItems.filter((item) => allowed.has(item.kind));
    toDelete.forEach((item) => deletePreservedAudio(item.id));
    setAllItems((current) => current.filter((item) => !allowed.has(item.kind)));
  }, [allItems, kindKey]);

  useEffect(() => {
    if (isNativeAvailable) startAudioPreservation();
    refresh();

    const queue = createRefreshQueue(refresh);
    const mediaSubscription = addAudioPreservedListener(queue.request);
    const appStateSubscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        if (isNativeAvailable) startAudioPreservation();
        refresh();
      }
    });

    return () => {
      queue.cancel();
      mediaSubscription.remove();
      appStateSubscription.remove();
    };
  }, [refresh]);

  return {
    items,
    supported,
    hasAccess,
    nativeAvailable: isNativeAvailable,
    refresh,
    requestAccess,
    remove,
    clearAll,
  };
}
