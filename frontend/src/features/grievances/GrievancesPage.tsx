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
  GRIEVANCE_STATUS_LABELS,
  NEXT_STATUSES,
  type Grievance,
  type GrievanceStatus,
  useGrievanceQueue,
  useMyGrievances,
  useRaiseGrievance,
  useUpdateGrievanceStatus,
} from './api';

const DETAILS_MAX = 2000;

/**
 * Grievances (Req 25.4). Every member can raise a grievance and follow their own; holders of
 * PRIVACY_REQUEST_HANDLE (Society_Admin) also see the society's queue and move grievances through
 * their lifecycle. Hiding controls is UX only; the server authorizes every call.
 */
export function GrievancesPage(): JSX.Element {
  const { has } = usePermissions();
  const canHandle = has('PRIVACY_REQUEST_HANDLE');

  useEffect(() => {
    document.title = 'Grievances \u00B7 Societix';
  }, []);

  return (
    <section aria-labelledby="grievances-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="grievances-heading"
        title="Grievances"
        description="Raise a concern about how your personal data is handled and follow its progress."
      />
      <div className="flex flex-col gap-10">
        <RaiseForm />
        <MyList />
        {canHandle && <HandlerQueue />}
      </div>
    </section>
  );
}

function RaiseForm(): JSX.Element {
  const { toast } = useToast();
  const raise = useRaiseGrievance();
  const [details, setDetails] = useState('');
  const [error, setError] = useState<string | undefined>(undefined);

  const submit = (): void => {
    const text = details.trim();
    if (!text) {
      setError('Describe your concern.');
      return;
    }
    if (text.length > DETAILS_MAX) {
      setError('Use 2,000 characters or fewer.');
      return;
    }
    setError(undefined);
    raise.mutate(text, {
      onSuccess: () => {
        toast({ tone: 'success', description: 'Your grievance was submitted.' });
        setDetails('');
      },
    });
  };

  return (
    <section aria-labelledby="raise-heading" className="flex flex-col gap-4">
      <h2 id="raise-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
        Raise a grievance
      </h2>
      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        {raise.isError && <Alert tone="danger">{describeApiError(raise.error)}</Alert>}
        <FormField
          label="What is your concern?"
          description={`${details.length.toLocaleString('en-IN')} of ${DETAILS_MAX.toLocaleString('en-IN')} characters`}
          error={error}
          required
        >
          <Textarea rows={5} value={details} onChange={(e) => setDetails(e.target.value)} />
        </FormField>
        <div>
          <Button type="submit" isLoading={raise.isPending}>
            Submit grievance
          </Button>
        </div>
      </form>
    </section>
  );
}

function StatusCell({ g }: { g: Grievance }): JSX.Element {
  return <>{GRIEVANCE_STATUS_LABELS[g.status]}</>;
}

function MyList(): JSX.Element {
  const [page, setPage] = useState(0);
  const mine = useMyGrievances(page);
  const data = mine.data;

  return (
    <section aria-labelledby="mine-heading" className="flex flex-col gap-4">
      <h2 id="mine-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
        Your grievances
      </h2>
      {mine.isLoading ? (
        <SkeletonText lines={3} label={'Loading your grievances\u2026'} />
      ) : mine.isError ? (
        <ErrorState description="We could not load your grievances." onRetry={() => void mine.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState title="No grievances" description="Grievances you raise appear here." />
      ) : (
        <>
          <Table caption="Your grievances">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Concern</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Raised</TableHeaderCell>
                <TableHeaderCell>Resolution</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((g) => (
                <TableRow key={g.id}>
                  <TableCell className="max-w-sm whitespace-pre-wrap">{g.details}</TableCell>
                  <TableCell>
                    <StatusCell g={g} />
                  </TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(g.createdAt)}</TableCell>
                  <TableCell>{g.resolutionNote ?? '\u2014'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Your grievances pages"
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

function HandlerQueue(): JSX.Element {
  const [status, setStatus] = useState<GrievanceStatus | ''>('OPEN');
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<Grievance | null>(null);
  const queue = useGrievanceQueue(status, page, true);
  const data = queue.data;

  return (
    <section aria-labelledby="queue-heading" className="flex flex-col gap-4">
      <h2 id="queue-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
        Society grievance queue
      </h2>
      <div className="max-w-xs">
        <FormField label="Status">
          <Select
            value={status}
            onChange={(e) => {
              setStatus(e.target.value as GrievanceStatus | '');
              setPage(0);
            }}
          >
            <option value="">All</option>
            {(Object.keys(GRIEVANCE_STATUS_LABELS) as GrievanceStatus[]).map((s) => (
              <option key={s} value={s}>
                {GRIEVANCE_STATUS_LABELS[s]}
              </option>
            ))}
          </Select>
        </FormField>
      </div>
      {queue.isLoading ? (
        <SkeletonText lines={3} label={'Loading grievances\u2026'} />
      ) : queue.isError ? (
        <ErrorState description="We could not load grievances." onRetry={() => void queue.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState title="No grievances" description="Nothing matches this filter." />
      ) : (
        <>
          <Table caption="Society grievances">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Concern</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Raised</TableHeaderCell>
                <TableHeaderCell>
                  <span className="sr-only">Actions</span>
                </TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((g) => (
                <TableRow key={g.id}>
                  <TableCell className="max-w-sm whitespace-pre-wrap">{g.details}</TableCell>
                  <TableCell>
                    <StatusCell g={g} />
                  </TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(g.createdAt)}</TableCell>
                  <TableCell className="text-right">
                    {NEXT_STATUSES[g.status].length > 0 && (
                      <Button variant="ghost" size="sm" onClick={() => setSelected(g)}>
                        Update
                      </Button>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Grievance queue pages"
            page={data.page}
            totalPages={data.totalPages}
            totalElements={data.totalElements}
            onPageChange={setPage}
          />
        </>
      )}
      {selected && <StatusDialog grievance={selected} onClose={() => setSelected(null)} />}
    </section>
  );
}

function StatusDialog({ grievance, onClose }: { grievance: Grievance; onClose: () => void }): JSX.Element {
  const { toast } = useToast();
  const update = useUpdateGrievanceStatus();
  const options = NEXT_STATUSES[grievance.status];
  const [status, setStatus] = useState<GrievanceStatus>(options[0] ?? grievance.status);
  const [note, setNote] = useState('');

  const submit = (): void => {
    update.mutate(
      { id: grievance.id, status, resolutionNote: note.trim() || null },
      {
        onSuccess: () => {
          toast({ tone: 'success', description: 'Grievance updated.' });
          onClose();
        },
      },
    );
  };

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent title="Update grievance" description="The member is shown the status and your note.">
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(e) => {
            e.preventDefault();
            submit();
          }}
        >
          {update.isError && <Alert tone="danger">{describeApiError(update.error)}</Alert>}
          <p className="whitespace-pre-wrap text-sm text-[var(--color-text-secondary)]">{grievance.details}</p>
          <FormField label="New status" required>
            <Select value={status} onChange={(e) => setStatus(e.target.value as GrievanceStatus)}>
              {options.map((s) => (
                <option key={s} value={s}>
                  {GRIEVANCE_STATUS_LABELS[s]}
                </option>
              ))}
            </Select>
          </FormField>
          <FormField label="Resolution note">
            <Textarea rows={3} value={note} onChange={(e) => setNote(e.target.value)} />
          </FormField>
          <DialogFooter>
            <Button variant="secondary" onClick={onClose} disabled={update.isPending}>
              Cancel
            </Button>
            <Button type="submit" isLoading={update.isPending}>
              Save
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
