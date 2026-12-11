import { useState } from 'react';
import { Alert, Button, useToast } from '@/components/ui';
import { FileUpload } from '@/components/FileUpload';
import { useAuth } from '@/hooks';
import { describeApiError } from '@/lib';
import { MAX_ATTACHMENTS, type MaintenanceRequest, requestAttachmentLink, useAddMaintenanceAttachment, useRemoveMaintenanceAttachment } from './api';
import { useMaintenanceAccess } from './access';

export function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

/**
 * Attachments of one request: list, download through a short-lived brokered link, add (any viewer
 * of the request), and remove (the person who added it, or a manager). UX only; the server decides.
 */
export function MaintenanceAttachments({ request: r }: { request: MaintenanceRequest }): JSX.Element {
  const { toast } = useToast();
  const { session } = useAuth();
  const access = useMaintenanceAccess();
  const add = useAddMaintenanceAttachment(r.id);
  const remove = useRemoveMaintenanceAttachment(r.id);
  const [uploadKey, setUploadKey] = useState(0);
  const userId = session?.user.id;

  const download = (attachmentId: string): void => {
    requestAttachmentLink(r.id, attachmentId).then(
      (link) => window.location.assign(link.path),
      (error: unknown) => toast({ tone: 'danger', description: describeApiError(error) }),
    );
  };

  return (
    <div className="mt-6">
      <h2 className="mb-2 text-base font-semibold text-[var(--color-text-primary)]">Attachments</h2>
      {r.attachments.length === 0 ? (
        <p className="text-sm text-[var(--color-text-secondary)]">No attachments.</p>
      ) : (
        <ul aria-label="Attachments" className="flex flex-col gap-2">
          {r.attachments.map((a) => (
            <li
              key={a.id}
              className="flex flex-wrap items-center gap-3 rounded-md border border-[var(--color-border)] px-3 py-2 text-sm"
            >
              <span className="min-w-0 flex-1 break-words font-medium">{a.name}</span>
              <span className="text-[var(--color-text-secondary)]">{formatFileSize(a.sizeBytes)}</span>
              <Button variant="secondary" size="sm" onClick={() => download(a.id)}>
                Download
              </Button>
              {(access.isManager || a.addedByUserId === userId) && (
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={remove.isPending}
                  onClick={() =>
                    remove.mutate(a.id, {
                      onError: (error) => toast({ tone: 'danger', description: describeApiError(error) }),
                    })
                  }
                >
                  Remove
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
      {add.isError && (
        <div className="mt-2">
          <Alert tone="danger">{describeApiError(add.error)}</Alert>
        </div>
      )}
      {r.attachments.length < MAX_ATTACHMENTS ? (
        <div className="mt-3">
          <FileUpload
            key={uploadKey}
            label={'Add an attachment'}
            disabled={add.isPending}
            onUploaded={(file) => add.mutate(file.id, { onSettled: () => setUploadKey((k) => k + 1) })}
          />
        </div>
      ) : (
        <p className="mt-2 text-sm text-[var(--color-text-secondary)]">
          {`The limit of ${MAX_ATTACHMENTS} attachments is reached.`}
        </p>
      )}
    </div>
  );
}
