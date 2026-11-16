import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import { Button, EmptyState, ErrorState, SkeletonText } from '@/components/ui';
import { usePermissions } from '@/hooks';
import { formatDateTimeIst } from '@/lib';
import { AudienceText, ExpandableBody } from './AnnouncementParts';
import { PublishAnnouncementDialog } from './PublishAnnouncementDialog';
import { type Announcement, useAnnouncements } from './api';

/**
 * Announcements of the signed-in user's society, newest first (Req 6.1, 6.7). The
 * server filters a resident's list to their target scope; the publish action is
 * shown only with ANNOUNCEMENT_PUBLISH (a UX affordance; the server authorizes).
 */
export function AnnouncementsPage(): JSX.Element {
  const { has } = usePermissions();

  useEffect(() => {
    document.title = 'Announcements · Societix';
  }, []);

  if (!has('ANNOUNCEMENT_VIEW')) {
    return (
      <section className="mx-auto max-w-3xl">
        <ErrorState title="No access to announcements" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  return <AnnouncementList canPublish={has('ANNOUNCEMENT_PUBLISH')} />;
}

function AnnouncementList({ canPublish }: { canPublish: boolean }): JSX.Element {
  const [page, setPage] = useState(0);
  const [publishOpen, setPublishOpen] = useState(false);
  const list = useAnnouncements(page);
  const data = list.data;

  const publishButton = canPublish ? (
    <Button onClick={() => setPublishOpen(true)}>Publish announcement</Button>
  ) : undefined;

  return (
    <section aria-labelledby="announcements-heading" className="mx-auto max-w-3xl">
      <PageHeader
        headingId="announcements-heading"
        title="Announcements"
        description="Official communications from your society, newest first."
        actions={publishButton}
      />

      {list.isLoading ? (
        <SkeletonText lines={5} label="Loading announcements…" />
      ) : list.isError ? (
        <ErrorState description="We could not load announcements." onRetry={() => void list.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState
          title="No announcements yet"
          description={
            canPublish
              ? 'Publish one to reach the whole society, a building, or a flat.'
              : 'Announcements from your society will show up here.'
          }
          action={publishButton}
        />
      ) : (
        <>
          <ul aria-label="Announcements" className="flex flex-col gap-3">
            {data.content.map((a) => (
              <AnnouncementItem key={a.id} announcement={a} />
            ))}
          </ul>
          <Pagination
            label="Announcement pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {canPublish && (
        <PublishAnnouncementDialog open={publishOpen} onOpenChange={setPublishOpen} onPublished={() => setPage(0)} />
      )}
    </section>
  );
}

function AnnouncementItem({ announcement: a }: { announcement: Announcement }): JSX.Element {
  return (
    <li>
      <article
        aria-labelledby={`announcement-${a.id}`}
        className="rounded-lg border border-[var(--color-border)] bg-[var(--color-surface)] px-4 py-3"
      >
        <h2 id={`announcement-${a.id}`} className="text-base font-semibold text-[var(--color-text-primary)]">
          <Link
            to={`/announcements/${a.id}`}
            className="hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
          >
            {a.title}
          </Link>
        </h2>
        <p className="mt-1 text-xs text-[var(--color-text-secondary)]">
          <time dateTime={a.publishedAt}>{formatDateTimeIst(a.publishedAt)}</time>
          <span aria-hidden="true"> · </span>
          <span className="sr-only">, </span>
          <span>
            To: <AudienceText announcement={a} />
          </span>
        </p>
        <ExpandableBody body={a.body} title={a.title} />
      </article>
    </li>
  );
}
