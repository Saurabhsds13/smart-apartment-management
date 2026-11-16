import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { cn } from '@/lib';
import { UNREAD_POLL_INTERVAL_MS, describeUnread, useUnreadCount } from './api';

/**
 * Header bell linking to the notification list, with an unread badge.
 *
 * - The link's accessible name carries the count ("Notifications, 3 unread"),
 *   so the visual badge is hidden from assistive technology (Req 19.5).
 * - The count is polled; when it changes after the first load, a polite live
 *   region announces the new count so screen-reader users learn about it
 *   without moving focus (Req 19.6).
 */
export function NotificationBell({
  refetchInterval = UNREAD_POLL_INTERVAL_MS,
}: {
  refetchInterval?: number;
}): JSX.Element {
  const { data: unread } = useUnreadCount({ refetchInterval });
  const previous = useRef<number | undefined>(undefined);
  const [announcement, setAnnouncement] = useState('');

  useEffect(() => {
    if (unread === undefined) return;
    if (previous.current !== undefined && previous.current !== unread) {
      setAnnouncement(
        unread === 0
          ? 'You have no unread notifications.'
          : `You have ${unread} unread notification${unread === 1 ? '' : 's'}.`,
      );
    }
    previous.current = unread;
  }, [unread]);

  const hasUnread = unread !== undefined && unread > 0;

  return (
    <>
      <Link
        to="/notifications"
        aria-label={describeUnread(unread)}
        className="relative inline-flex h-9 w-9 items-center justify-center rounded-md text-[var(--color-on-foundation)] transition-colors hover:bg-[var(--color-navy-700)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-teal-300)]"
      >
        <svg aria-hidden="true" focusable="false" viewBox="0 0 24 24" className="h-5 w-5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="M6 8a6 6 0 1 1 12 0c0 7 3 9 3 9H3s3-2 3-9" />
          <path d="M10.3 21a1.94 1.94 0 0 0 3.4 0" />
        </svg>
        {hasUnread && (
          <span
            aria-hidden="true"
            data-testid="notification-badge"
            className={cn(
              'absolute -right-1 -top-1 min-w-5 rounded-full border-2 border-[var(--color-foundation)] px-1',
              'bg-[var(--color-danger-500)] text-center text-[0.6875rem] font-semibold leading-4 text-white tabular-nums',
            )}
          >
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </Link>
      <div role="status" aria-live="polite" data-testid="notification-announcer" className="sr-only">
        {announcement}
      </div>
    </>
  );
}
