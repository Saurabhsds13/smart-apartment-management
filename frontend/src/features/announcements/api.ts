import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';
import { notificationKeys } from '@/features/notifications/api';

/** Mirrors the backend AnnouncementTargetType enum (Req 6.4, 6.5). */
export type AnnouncementTargetType = 'SOCIETY' | 'BUILDING' | 'FLAT';

/** Mirrors the backend AnnouncementView contract (Req 6.1). */
export interface Announcement {
  id: string;
  title: string;
  body: string;
  targetType: AnnouncementTargetType;
  /** The targeted building/flat id; null for a society-wide announcement. */
  targetId: string | null;
  publishedByUserId: string;
  publishedAt: string;
}

/** Body of POST /announcements. */
export interface AnnouncementInput {
  title: string;
  body: string;
  targetType: AnnouncementTargetType;
  targetId: string | null;
}

export const ANNOUNCEMENTS_PAGE_SIZE = 20;

// No society id anywhere: tenant scope and the resident's target scope are applied
// by the server from the session (Req 1.2, 6.7).
export const announcementKeys = {
  all: ['announcements'] as const,
  list: (page: number) => ['announcements', 'list', page] as const,
  detail: (id: string) => ['announcements', 'detail', id] as const,
};

/** Newest first; the server orders by publish time and filters to the caller's scope. */
export function useAnnouncements(page: number) {
  return useQuery({
    queryKey: announcementKeys.list(page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<Announcement>>('/announcements', {
        query: { page, size: ANNOUNCEMENTS_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
  });
}

export function useAnnouncement(id: string) {
  return useQuery({
    queryKey: announcementKeys.detail(id),
    queryFn: ({ signal }) => apiClient.get<Announcement>(`/announcements/${encodeURIComponent(id)}`, { signal }),
  });
}

export function usePublishAnnouncement() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: AnnouncementInput) => apiClient.post<Announcement>('/announcements', input),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: announcementKeys.all });
      // Publishing creates in-app notifications (Req 6.3); the publisher may be a recipient too.
      void qc.invalidateQueries({ queryKey: notificationKeys.all });
    },
  });
}
