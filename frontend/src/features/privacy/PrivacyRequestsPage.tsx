import { useEffect, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  Alert,
  Button,
  Dialog,
  DialogContent,
  DialogFooter,
  EmptyState,
  ErrorState,
  FormField,
  Select,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
  Textarea,
  useToast,
} from '@/components/ui';
import { usePermissions } from '@/hooks';
import { describeApiError, formatDateIst } from '@/lib';
import {
  REQUEST_STATUS_LABELS,
  REQUEST_TYPE_LABELS,
  type DataPrincipalRequest,
  type RequestOutcome,
  type RequestStatus,
  useProcessRequest,
  useRequestQueue,
} from './api';

const NOTE_MAX = 2000;

/**
 * Handler queue for data-principal requests (Req 25.1-25.3). Visible to holders of
 * PRIVACY_REQUEST_HANDLE (Society_Admin); the server authorizes every call. Fulfilling an access
 * request returns the member's data once, so it is shown for download in the result dialog.
 */
export function PrivacyRequestsPage(): JSX.Element {
  const { has } = usePermissions();
  const canHandle = has('PRIVACY_REQUEST_HANDLE');
  const [status, setStatus] = useState<RequestStatus | ''>('submitted');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<DataPrincipalRequest | null>(null);
  const [result, setResult] = useState<DataPrincipalRequest | null>(null);
  const queue = useRequestQueue(status, page, canHandle);

  useEffect(() => {
    document.title = 'Data requests \u00B7 Societix';
  }, []);

  if (!canHandle) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to data requests" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  const data = queue.data;

  return (
    <section aria-labelledby="requests-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="requests-heading"
        title="Data requests"
        description="Requests from members to access, correct, or erase their personal data."
      />
      <div className="mb-4 max-w-xs">
        <FormField label="Status">
          <Select
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as RequestStatus | '');
              setPage(0);
            }}
          >
            <option value="submitted">Open</option>
            <option value="fulfilled">Fulfilled</option>
            <option value="rejected">Rejected</option>
            <option value="">All</option>
          </Select>
        </FormField>
      </div>

      {queue.isLoading ? (
        <SkeletonText lines={4} label={'Loading requests\u2026'} />
      ) : queue.isError ? (
        <ErrorState description="We could not load data requests." onRetry={() => void queue.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState title="No requests" description="Nothing matches this filter." />
      ) : (
        <>
          <Table caption="Data-principal requests">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Request</TableHeaderCell>
                <TableHeaderCell>Details</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Submitted</TableHeaderCell>
                <TableHeaderCell>
                  <span className="sr-only">Actions</span>
                </TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((r) => (
                <TableRow key={r.id}>
                  <TableCell className="font-medium">{REQUEST_TYPE_LABELS[r.type]}</TableCell>
                  <TableCell className="max-w-xs truncate">{r.details ?? '\u2014'}</TableCell>
                  <TableCell>{REQUEST_STATUS_LABELS[r.status]}</TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(r.createdAt)}</TableCell>
                  <TableCell className="text-right">
                    {r.status === 'submitted' && (
                      <Button variant="ghost" size="sm" onClick={() => setSelected(r)}>
                        Handle
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Data requests pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}

      {selected && (
        <HandleDialog
          request={selected}
          onClose={() => setSelected(null)}
          onDone={(done) => {
            setSelected(null);
            if (done.export) setResult(done);
          }}
        />
      )}
      {result && <ExportDialog request={result} onClose={() => setResult(null)} />}
    </section>
  );
}

function HandleDialog({
  request,
  onClose,
  onDone,
}: {
  request: DataPrincipalRequest;
  onClose: () => void;
  onDone: (done: DataPrincipalRequest) => void;
}): JSX.Element {
  const { toast } = useToast();
  const process = useProcessRequest();
  const [outcome, setOutcome] = useState<RequestOutcome>('FULFIL');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | undefined>(undefined);

  const submit = (): void => {
    const text = note.trim();
    if (text.length > NOTE_MAX) {
      setError('Use 2,000 characters or fewer.');
      return;
    }
    if (outcome === 'REJECT' && !text) {
      setError('Give the member a reason for rejecting.');
      return;
    }
    setError(undefined);
    process.mutate(
      { id: request.id, outcome, note: text || null },
      {
        onSuccess: (done) => {
          toast({ tone: 'success', description: outcome === 'FULFIL' ? 'Request fulfilled.' : 'Request rejected.' });
          onDone(done);
        },
      },
    );
  };

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent
        title={`Handle request: ${REQUEST_TYPE_LABELS[request.type]}`}
        description="Fulfilling applies the change to the member's data. This is recorded in the audit trail."
      >
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
        >
          {process.isError && <Alert tone="danger">{describeApiError(process.error)}</Alert>}
          {request.type === 'erasure' && outcome === 'FULFIL' && (
            <Alert tone="warning">
              Erasure removes the member's personal details. Financial records are retained as required by law.
            </Alert>
          )}
          {request.details && (
            <p className="text-sm text-[var(--color-text-secondary)]">Member's details: {request.details}</p>
          )}
          <FormField label="Outcome" required>
            <Select value={outcome} onChange={(e) => setOutcome(e.target.value as RequestOutcome)}>
              <option value="FULFIL">Fulfil the request</option>
              <option value="REJECT">Reject the request</option>
            </Select>
          </FormField>
          <FormField label="Note to the member" required={outcome === 'REJECT'} error={error}>
            <Textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} />
          </FormField>
          <DialogFooter>
            <Button variant="secondary" onClick={onClose} disabled={process.isPending}>
              Cancel
            </Button>
            <Button type="submit" variant={outcome === 'REJECT' ? 'danger' : 'primary'} isLoading={process.isPending}>
              {outcome === 'FULFIL' ? 'Fulfil request' : 'Reject request'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function ExportDialog({ request, onClose }: { request: DataPrincipalRequest; onClose: () => void }): JSX.Element {
  const json = JSON.stringify(request.export, null, 2);

  const download = (): void => {
    const url = URL.createObjectURL(new Blob([json], { type: 'application/json' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = `personal-data-${request.id}.json`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent
        title="Personal data export"
        description="This export is shown once. Download it and share it with the member securely."
        className="max-h-[calc(100vh-2rem)] w-[min(44rem,calc(100vw-2rem))] overflow-y-auto"
      >
        <pre
          tabIndex={0}
          aria-label="Exported personal data"
          className="max-h-80 overflow-auto rounded-md border border-[var(--color-border)] bg-[var(--color-surface-sunken)] p-3 text-xs"
        >
          {json}
        </pre>
        <DialogFooter>
          <Button variant="secondary" onClick={onClose}>
            Close
          </Button>
          <Button onClick={download}>Download JSON</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
