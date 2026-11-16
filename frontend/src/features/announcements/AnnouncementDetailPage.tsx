import { useEffect } from 'react';
import { Link, useParams } from 'react-router-dom';
import { PageHeader } from '@/components/PageHeader';
import { ErrorState, SkeletonText } from '@/components/ui';
import { ApiError, formatDateTimeIst } from '@/lib';
import { AudienceText } from './AnnouncementParts';
import { useAnnouncement } from './api';

/** One announcement in full (Req 6.1). Out-of-scope ids are a 404 from the server (Req 6.7). */
export function AnnouncementDetailPage(): JSX.Element {
  const { announcementId = '' } = useParams();
  const announcement = useAnnouncement(announcementId);
  const a = announcement.data;

  useEffect(() => {
    document.title = `${a ? a.title : 'Announcement'} · Societix`;
  }, [a]);

  const breadcrumb = (
    <Link to="/announcements" className="font-medium text-[var(--color-accent)] hover:underline">
      Announcements
    </Link>
  );

  if (announcement.isLoading) {
    return (
      <section className="mx-auto max-w-3xl">
        <SkeletonText lines={5} label="Loading announcement…" />
      </section>
    );
  }
  if (announcement.isError || !a) {
    const notFound = announcement.error instanceof ApiError && announcement.error.status === 404;
    return (
      <section className="mx-auto max-w-3xl">
        <div className="mb-4 text-sm">{breadcrumb}</div>
        <ErrorState
          title={notFound ? 'Announcement not found' : 'Something went wrong'}
          description={notFound ? 'It may not be addressed to you, or it no longer exists.' : 'We could not load this announcement.'}
          {...(notFound ? {} : { onRetry: () => void announcement.refetch() })}
        />
      </section>
    );
  }

  return (
    <section aria-labelledby="announcement-heading" className="mx-auto max-w-3xl">
      <PageHeader
        headingId="announcement-heading"
        breadcrumb={breadcrumb}
        title={a.title}
        description={
          <>
            <time dateTime={a.publishedAt}>{formatDateTimeIst(a.publishedAt)}</time>
            <span aria-hidden="true"> · </span>
            <span className="sr-only">, </span>
            To: <AudienceText announcement={a} />
          </>
        }
      />
      {a.body ? (
        <p className="whitespace-pre-line break-words text-[var(--color-text-primary)]">{a.body}</p>
      ) : (
        <p className="text-sm text-[var(--color-text-secondary)]">This announcement has no message.</p>
      )}
    </section>
  );
}
