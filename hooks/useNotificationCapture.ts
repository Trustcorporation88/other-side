import { AppState } from 'react-native';
import { useCallback, useEffect, useState } from 'react';

import {
  addNotificationListener,
  addNotificationsRestoredListener,
  getCapturedNotifications,
  isListenerEnabled,
  isNativeAvailable,
  type CapturedNotification,
} from '@otherside/notification-capture';
import { newestFirst } from '@/lib/messageOrder';
import { createRefreshQueue } from '@/lib/refreshQueue';

export function useNotificationCapture() {
  const [notifications, setNotifications] = useState<CapturedNotification[]>([]);
  const [listenerEnabled, setListenerEnabled] = useState(false);

  const refresh = useCallback(() => {
    if (!isNativeAvailable) {
      setNotifications([]);
      setListenerEnabled(false);
      return;
    }

    const records = getCapturedNotifications();
    setNotifications(newestFirst(Array.isArray(records) ? records : []));
    setListenerEnabled(isListenerEnabled());
  }, []);

  useEffect(() => {
    refresh();
    const queue = createRefreshQueue(refresh);
    const eventSubscription = addNotificationListener(queue.request);
    const restoredSubscription = addNotificationsRestoredListener(refresh);
    const appStateSubscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') refresh();
    });

    return () => {
      queue.cancel();
      eventSubscription.remove();
      restoredSubscription.remove();
      appStateSubscription.remove();
    };
  }, [refresh]);

  return {
    notifications,
    listenerEnabled,
    nativeAvailable: isNativeAvailable,
    refresh,
  };
}
