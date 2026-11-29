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
    const eventSubscription = addNotificationListener(refresh);
    const restoredSubscription = addNotificationsRestoredListener(refresh);
    const appStateSubscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') refresh();
    });

    return () => {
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
