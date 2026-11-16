import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';

/** Mirrors the backend NotificationView contract (Req 15.2). */
export interface Notification {
  id: string;
  type: string;
  title: string;
  body: string | null;
  data: Record<string, string> | null;
  read: boolean;
  createdAt: string;
  readAt: string | null;
}

export interface NotificationPage {
  content: Notification[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type NotificationFilter = 'all' | 'unread';

export const NOTIFICATION_PAGE_SIZE = 20;

/** How often the header badge re-checks the unread count. */
export const UNREAD_POLL_INTERVAL_MS = 30_000;

// Query keys carry no user or society id: the server scopes notifications to the
// signed-in recipient, and the cache is cleared on sign-out (Req 1.2, 15.2).
export const notificationKeys = {
  all: ['notifications'] as const,
  list: (filter: NotificationFilter, page: number) => ['notifications', 'list', filter, page] as const,
  unreadCount: ['notifications', 'unread-count'] as const,
};

export function useNotifications(filter: NotificationFilter, page: number) {
  return useQuery({
    queryKey: notificationKeys.list(filter, page),
    queryFn: ({ signal }) =>
      apiClient.get<NotificationPage>('/notifications', {
        query: { read: filter === 'unread' ? false : undefined, page, size: NOTIFICATION_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useUnreadCount({
  enabled = true,
  refetchInterval = UNREAD_POLL_INTERVAL_MS,
}: { enabled?: boolean; refetchInterval?: number } = {}) {
  return useQuery({
    queryKey: notificationKeys.unreadCount,
    queryFn: ({ signal }) => apiClient.get<{ unread: number }>('/notifications/unread-count', { signal }),
    select: (data) => data.unread,
    enabled,
    refetchInterval,
  });
}

export function useMarkNotificationRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => apiClient.post<Notification>(`/notifications/${encodeURIComponent(id)}/read`),
    onSuccess: () => qc.invalidateQueries({ queryKey: notificationKeys.all }),
  });
}

export function useMarkAllNotificationsRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: () => apiClient.post<{ updated: number }>('/notifications/read-all'),
    onSuccess: () => qc.invalidateQueries({ queryKey: notificationKeys.all }),
  });
}

/** Accessible name for the header badge, e.g. "Notifications, 3 unread". */
export function describeUnread(count: number | undefined): string {
  if (count === undefined) return 'Notifications';
  if (count === 0) return 'Notifications, none unread';
  return `Notifications, ${count} unread`;
}
