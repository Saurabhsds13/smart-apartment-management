import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import { Button, EmptyState, ErrorState, SkeletonText, useToast } from '@/components/ui';
import { cn, describeApiError, formatDateTimeIst } from '@/lib';
import {
  type Notification,
  type NotificationFilter,
  useMarkAllNotificationsRead,
  useMarkNotificationRead,
  useNotifications,
  useUnreadCount,
} from './api';

const FILTERS: ReadonlyArray<{ value: NotificationFilter; label: string }> = [
  { value: 'all', label: 'All' },
  { value: 'unread', label: 'Unread' },
];

/**
 * The signed-in user's own notifications (Req 15.2). Each entry states whether
 * it is read or unread in text, not by colour alone (Req 19.1), and the result
 * of mark-as-read actions is announced through toasts (Req 19.6).
 */
export function NotificationsPage(): JSX.Element {
  const { toast } = useToast();
  const [filter, setFilter] = useState<NotificationFilter>('all');
  const [page, setPage] = useState(0);

  useEffect(() => {
    document.title = 'Notifications · Societix';
  }, []);

  const list = useNotifications(filter, page);
  const { data: unread } = useUnreadCount();
  const markRead = useMarkNotificationRead();
  const markAll = useMarkAllNotificationsRead();

  const data = list.data;

  // Marking the last unread item on a later page can leave that page empty.
  useEffect(() => {
    if (data && data.content.length === 0 && page > 0) {
      setPage(Math.max(0, data.totalPages - 1));
    }
  }, [data, page]);

  const changeFilter = (next: NotificationFilter): void => {
    setFilter(next);
    setPage(0);
  };

  const onMarkRead = (n: Notification): void => {
    markRead.mutate(n.id, {
      onError: (error) => toast({ tone: 'danger', description: describeApiError(error) }),
    });
  };

  const onMarkAll = (): void => {
    markAll.mutate(undefined, {
      onSuccess: ({ updated }) =>
        toast({
          tone: 'success',
          description:
            updated === 0
              ? 'No unread notifications.'
              : `Marked ${updated} notification${updated === 1 ? '' : 's'} as read.`,
        }),
      onError: (error) => toast({ tone: 'danger', description: describeApiError(error) }),
    });
  };

  return (
    <section aria-labelledby="notifications-heading" className="mx-auto max-w-3xl">
      <PageHeader
        headingId="notifications-heading"
        title="Notifications"
        description={
          unread === undefined
            ? 'Updates about activity in your society that concerns you.'
            : unread === 0
              ? 'You are all caught up.'
              : `You have ${unread} unread notification${unread === 1 ? '' : 's'}.`
        }
        actions={
          <Button variant="secondary" onClick={onMarkAll} isLoading={markAll.isPending} disabled={markAll.isPending || !unread}>
            Mark all as read
          </Button>
        }
      />

      <div role="group" aria-label="Show notifications" className="mb-4 inline-flex rounded-md border border-[var(--color-border-strong)] p-0.5">
        {FILTERS.map((f) => (
          <button
            key={f.value}
            type="button"
            aria-pressed={filter === f.value}
            onClick={() => changeFilter(f.value)}
            className={cn(
              'rounded px-3 py-1.5 text-sm font-medium transition-colors',
              'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]',
              filter === f.value
                ? 'bg-[var(--color-accent-subtle)] text-[var(--color-accent-active)] underline underline-offset-4'
                : 'text-[var(--color-text-secondary)] hover:bg-[var(--color-surface-sunken)]',
            )}
          >
            {f.label}
          </button>
        ))}
      </div>

      {list.isLoading ? (
        <SkeletonText lines={5} label="Loading notifications…" />
      ) : list.isError ? (
        <ErrorState description="We could not load your notifications." onRetry={() => void list.refetch()} />
      ) : !data || data.content.length === 0 ? (
        filter === 'unread' ? (
          <EmptyState title="No unread notifications" description="You have read everything. Nice." />
        ) : (
          <EmptyState title="No notifications yet" description="Updates that concern you will show up here." />
        )
      ) : (
        <>
          <ul aria-label={filter === 'unread' ? 'Unread notifications' : 'All notifications'} className="flex flex-col gap-2">
            {data.content.map((n) => (
              <NotificationItem
                key={n.id}
                notification={n}
                onMarkRead={onMarkRead}
                pending={markRead.isPending && markRead.variables === n.id}
              />
            ))}
          </ul>
          <Pagination
            label="Notification pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}
    </section>
  );
}

const VISITOR_NOTIFICATION_TYPES: ReadonlyArray<string> = ['VISITOR_ARRIVED', 'VISITOR_DECISION_RECORDED'];

/** Visitor notifications link to the visit they are about, when the server says which (Req 11.2). */
function visitorLink(n: Notification): string | null {
  const id = n.data?.visitorRecordId;
  return VISITOR_NOTIFICATION_TYPES.includes(n.type) && id ? `/visitors/${encodeURIComponent(id)}` : null;
}

function NotificationItem({
  notification: n,
  onMarkRead,
  pending,
}: {
  notification: Notification;
  onMarkRead: (n: Notification) => void;
  pending: boolean;
}): JSX.Element {
  const visitorPath = visitorLink(n);
  return (
    <li
      data-read={n.read}
      className={cn(
        'flex items-start gap-3 rounded-lg border px-4 py-3',
        n.read
          ? 'border-[var(--color-border)] bg-[var(--color-surface)]'
          : 'border-[var(--color-accent)] border-l-4 bg-[var(--color-accent-subtle)]',
      )}
    >
      {/* Shape differs too (filled vs hollow), so state never relies on colour alone. */}
      <span
        aria-hidden="true"
        className={cn(
          'mt-1.5 h-2.5 w-2.5 shrink-0 rounded-full border-2 border-[var(--color-accent)]',
          n.read ? 'bg-transparent' : 'bg-[var(--color-accent)]',
        )}
      />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <p className={cn('text-sm text-[var(--color-text-primary)]', n.read ? 'font-normal' : 'font-semibold')}>
            {n.title}
          </p>
          <span
            className={cn(
              'rounded-full px-2 py-0.5 text-xs font-medium',
              n.read
                ? 'border border-[var(--color-border)] text-[var(--color-text-secondary)]'
                : 'bg-[var(--color-accent)] text-[var(--color-on-accent)]',
            )}
          >
            {n.read ? 'Read' : 'Unread'}
          </span>
        </div>
        {n.body && <p className="mt-1 text-sm text-[var(--color-text-secondary)]">{n.body}</p>}
        {visitorPath && (
          <p className="mt-1 text-sm">
            <Link
              to={visitorPath}
              className="font-medium text-[var(--color-accent)] underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
            >
              View visitor
            </Link>
          </p>
        )}
        <p className="mt-1 text-xs text-[var(--color-text-secondary)]">
          <time dateTime={n.createdAt}>{formatDateTimeIst(n.createdAt)}</time>
        </p>
      </div>
      {!n.read && (
        <Button
          variant="ghost"
          size="sm"
          aria-label={`Mark "${n.title}" as read`}
          onClick={() => onMarkRead(n)}
          isLoading={pending}
        >
          Mark as read
        </Button>
      )}
    </li>
  );
}
