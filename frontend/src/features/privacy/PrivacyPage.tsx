import { useEffect, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import { Pagination } from '@/components/Pagination';
import {
  Alert,
  Button,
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
import { describeApiError, formatDateIst } from '@/lib';
import {
  REQUEST_STATUS_LABELS,
  REQUEST_TYPE_LABELS,
  type PrivacyNotice,
  type RequestType,
  useMyConsents,
  useMyRequests,
  usePrivacyNotice,
  useRecordConsent,
  useSubmitRequest,
  useWithdrawConsent,
} from './api';

const DETAILS_MAX = 2000;

/** Readable label for a purpose code such as RESIDENT_DIRECTORY. */
export function purposeLabel(code: string): string {
  const text = code.toLowerCase().replace(/_/g, ' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

/**
 * Member self-service for privacy (Req 18.5-18.7, 25.1-25.3): read the notice, grant or withdraw
 * consent for consent-based purposes, and raise or follow requests to access, correct, or erase
 * personal data. Everything is scoped to the signed-in member by the server.
 */
export function PrivacyPage(): JSX.Element {
  useEffect(() => {
    document.title = 'Privacy & data \u00B7 Societix';
  }, []);

  return (
    <section aria-labelledby="privacy-heading" className="mx-auto max-w-4xl">
      <PageHeader
        headingId="privacy-heading"
        title="Privacy & data"
        description="See how your data is used, manage your consent, and ask to access, correct, or erase your data."
      />
      <div className="flex flex-col gap-10">
        <NoticeAndConsents />
        <SubmitRequestForm />
        <MyRequests />
      </div>
    </section>
  );
}

function NoticeAndConsents(): JSX.Element {
  const { toast } = useToast();
  const notice = usePrivacyNotice();
  const consents = useMyConsents();
  const record = useRecordConsent();
  const withdraw = useWithdrawConsent();

  if (notice.isLoading || consents.isLoading) {
    return <SkeletonText lines={5} label={'Loading privacy notice\u2026'} />;
  }
  if (notice.isError || consents.isError || !notice.data) {
    return (
      <ErrorState
        description="We could not load the privacy notice."
        onRetry={() => {
          void notice.refetch();
          void consents.refetch();
        }}
      />
    );
  }

  const data: PrivacyNotice = notice.data;
  const granted = new Set((consents.data ?? []).filter((c) => c.granted).map((c) => c.purpose));
  const busy = record.isPending || withdraw.isPending;

  const toggle = (purpose: string, on: boolean): void => {
    const done = (message: string) => ({
      onSuccess: () => toast({ tone: 'success', description: message }),
      onError: (error: unknown) => toast({ tone: 'danger', description: describeApiError(error) }),
    });
    if (on) {
      record.mutate({ purpose, noticeVersion: data.version }, done('Consent saved.'));
    } else {
      withdraw.mutate(purpose, done('Consent withdrawn.'));
    }
  };

  return (
    <section aria-labelledby="notice-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="notice-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Privacy notice
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Version {data.version}. {data.summary}
        </p>
      </div>
      <Table caption="Why your data is processed and your consent choices">
        <TableHead>
          <TableRow>
            <TableHeaderCell>Purpose</TableHeaderCell>
            <TableHeaderCell>Basis</TableHeaderCell>
            <TableHeaderCell>Your consent</TableHeaderCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {data.purposes.map((p) => (
            <TableRow key={p.purpose}>
              <TableCell>
                <span className="font-medium">{purposeLabel(p.purpose)}</span>
                <span className="block text-xs text-[var(--color-text-secondary)]">{p.description}</span>
              </TableCell>
              <TableCell>{purposeLabel(p.lawfulGround)}</TableCell>
              <TableCell>
                {p.consentRequired ? (
                  <label className="flex items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      className="h-4 w-4 accent-[var(--color-accent)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[var(--color-focus-ring)]"
                      checked={granted.has(p.purpose)}
                      disabled={busy}
                      onChange={(e) => toggle(p.purpose, e.target.checked)}
                    />
                    <span>
                      {granted.has(p.purpose) ? 'Granted' : 'Not granted'}
                      <span className="sr-only"> for {purposeLabel(p.purpose)}</span>
                    </span>
                  </label>
                ) : (
                  <span className="text-sm text-[var(--color-text-secondary)]">Not needed</span>
                )}
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </section>
  );
}

const TYPES: ReadonlyArray<RequestType> = ['access', 'correction', 'erasure'];

function SubmitRequestForm(): JSX.Element {
  const { toast } = useToast();
  const submit = useSubmitRequest();
  const [type, setType] = useState<RequestType>('access');
  const [details, setDetails] = useState('');
  const [error, setError] = useState<string | undefined>(undefined);

  const onSubmit = (): void => {
    const text = details.trim();
    if (type === 'correction' && !text) {
      setError('Enter the corrected name.');
      return;
    }
    if (text.length > DETAILS_MAX) {
      setError('Use 2,000 characters or fewer.');
      return;
    }
    setError(undefined);
    submit.mutate(
      { type, details: text || null },
      {
        onSuccess: () => {
          toast({ tone: 'success', description: 'Your request was submitted.' });
          setDetails('');
        },
      },
    );
  };

  return (
    <section aria-labelledby="request-heading" className="flex flex-col gap-4">
      <h2 id="request-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
        Make a request about your data
      </h2>
      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          onSubmit();
        }}
      >
        {submit.isError && <Alert tone="danger">{describeApiError(submit.error)}</Alert>}
        <FormField label="Request type" required>
          <Select value={type} onChange={(e) => setType(e.target.value as RequestType)}>
            {TYPES.map((t) => (
              <option key={t} value={t}>
                {REQUEST_TYPE_LABELS[t]}
              </option>
            ))}
          </Select>
        </FormField>
        <FormField
          label={type === 'correction' ? 'Corrected name' : 'Details (optional)'}
          description={type === 'erasure' ? 'Erasure removes your personal details. Some financial records must be retained by law.' : undefined}
          error={error}
          required={type === 'correction'}
        >
          <Textarea rows={3} value={details} onChange={(e) => setDetails(e.target.value)} />
        </FormField>
        <div>
          <Button type="submit" isLoading={submit.isPending}>
            Submit request
          </Button>
        </div>
      </form>
    </section>
  );
}

function MyRequests(): JSX.Element {
  const [page, setPage] = useState(0);
  const requests = useMyRequests(page);
  const data = requests.data;

  return (
    <section aria-labelledby="my-requests-heading" className="flex flex-col gap-4">
      <h2 id="my-requests-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
        Your requests
      </h2>
      {requests.isLoading ? (
        <SkeletonText lines={3} label={'Loading your requests\u2026'} />
      ) : requests.isError ? (
        <ErrorState description="We could not load your requests." onRetry={() => void requests.refetch()} />
      ) : !data || data.content.length === 0 ? (
        <EmptyState title="No requests yet" description="Requests you submit appear here." />
      ) : (
        <>
          <Table caption="Your data requests">
            <TableHead>
              <TableRow>
                <TableHeaderCell>Request</TableHeaderCell>
                <TableHeaderCell>Status</TableHeaderCell>
                <TableHeaderCell>Submitted</TableHeaderCell>
                <TableHeaderCell>Outcome note</TableHeaderCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((r) => (
                <TableRow key={r.id}>
                  <TableCell>{REQUEST_TYPE_LABELS[r.type]}</TableCell>
                  <TableCell>{REQUEST_STATUS_LABELS[r.status]}</TableCell>
                  <TableCell className="tabular-nums">{formatDateIst(r.createdAt)}</TableCell>
                  <TableCell>{r.resolutionNote ?? '\u2014'}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          <Pagination
            label="Your requests pages"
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
