import { useEffect, useState } from 'react';
import { PageHeader } from '@/components/PageHeader';
import {
  Alert,
  Button,
  EmptyState,
  ErrorState,
  FormField,
  Input,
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
import { useAuth, usePermissions } from '@/hooks';
import { describeApiError, formatDateTimeIst } from '@/lib';
import { residentName, useResidentDirectory } from '@/features/residents/api';
import {
  CHILD_HANDLING_LABELS,
  type ChildDataHandling,
  useBreaches,
  useChildFlags,
  useFlagChild,
  useMarkBreachNotified,
  useProcessors,
  useRecordBreach,
  useRecordProcessor,
  useUnflagChild,
} from './api';

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * Compliance records (Req 25.6-25.8): breach log, data-processor register, and children's-data
 * flags. Needs PRIVACY_REQUEST_HANDLE. A Society_Admin works within their own society; a platform
 * admin sees every society and names the society when recording. The server authorizes every call.
 */
export function CompliancePage(): JSX.Element {
  const { has } = usePermissions();
  const { session } = useAuth();
  const allowed = has('PRIVACY_REQUEST_HANDLE');
  const platform = Boolean(session?.platformAdmin);

  useEffect(() => {
    document.title = 'Compliance \u00B7 Societix';
  }, []);

  if (!allowed) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to compliance records" description="Ask your society administrator if you need it." />
      </section>
    );
  }

  return (
    <section aria-labelledby="compliance-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="compliance-heading"
        title="Compliance"
        description="Breach records, data processors, and children's data handling."
      />
      <div className="flex flex-col gap-10">
        <BreachSection platform={platform} />
        <ProcessorSection platform={platform} />
        {!platform && <ChildrenSection />}
      </div>
    </section>
  );
}

function SocietyIdField({
  value,
  onChange,
  error,
}: {
  value: string;
  onChange: (v: string) => void;
  error: string | undefined;
}): JSX.Element {
  return (
    <FormField label="Society id" description="The society this record is about." error={error} required>
      <Input value={value} onChange={(e) => onChange(e.target.value)} placeholder="00000000-0000-0000-0000-000000000000" />
    </FormField>
  );
}

function scopeLabel(societyId: string | null): string {
  return societyId ?? 'Platform';
}

function BreachSection({ platform }: { platform: boolean }): JSX.Element {
  const { toast } = useToast();
  const breaches = useBreaches();
  const record = useRecordBreach();
  const notify = useMarkBreachNotified();
  const [societyId, setSocietyId] = useState('');
  const [detectedAt, setDetectedAt] = useState('');
  const [summary, setSummary] = useState('');
  const [errors, setErrors] = useState<{ society?: string; detected?: string; summary?: string }>({});

  const submit = (): void => {
    const next: typeof errors = {};
    if (platform && !UUID_PATTERN.test(societyId.trim())) next.society = 'Enter a valid society id.';
    const when = detectedAt ? new Date(detectedAt) : null;
    if (!when || Number.isNaN(when.getTime())) next.detected = 'Enter when the breach was detected.';
    else if (when.getTime() > Date.now()) next.detected = 'The detection time cannot be in the future.';
    if (!summary.trim()) next.summary = 'Describe the breach.';
    setErrors(next);
    if (Object.keys(next).length > 0 || !when) return;
    record.mutate(
      { societyId: platform ? societyId.trim() : null, detectedAt: when.toISOString(), summary: summary.trim() },
      {
        onSuccess: () => {
          toast({ tone: 'success', description: 'Breach recorded.' });
          setSummary('');
          setDetectedAt('');
        },
      },
    );
  };

  return (
    <section aria-labelledby="breach-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="breach-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Breach records
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Record a personal-data breach and note when the affected people and the regulator were told.
        </p>
      </div>
      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        {record.isError && <Alert tone="danger">{describeApiError(record.error)}</Alert>}
        {platform && <SocietyIdField value={societyId} onChange={setSocietyId} error={errors.society} />}
        <FormField label="Detected at" error={errors.detected} required>
          <Input type="datetime-local" value={detectedAt} onChange={(e) => setDetectedAt(e.target.value)} />
        </FormField>
        <FormField label="Summary" error={errors.summary} required>
          <Textarea rows={3} value={summary} onChange={(e) => setSummary(e.target.value)} />
        </FormField>
        <div>
          <Button type="submit" isLoading={record.isPending}>
            Record breach
          </Button>
        </div>
      </form>

      {breaches.isLoading ? (
        <SkeletonText lines={3} label={'Loading breach records\u2026'} />
      ) : breaches.isError ? (
        <ErrorState description="We could not load breach records." onRetry={() => void breaches.refetch()} />
      ) : (breaches.data ?? []).length === 0 ? (
        <EmptyState title="No breaches recorded" description="Recorded breaches appear here." />
      ) : (
        <Table caption="Breach records">
          <TableHead>
            <TableRow>
              {platform && <TableHeaderCell>Society</TableHeaderCell>}
              <TableHeaderCell>Detected</TableHeaderCell>
              <TableHeaderCell>Summary</TableHeaderCell>
              <TableHeaderCell>Notified</TableHeaderCell>
              <TableHeaderCell>
                <span className="sr-only">Actions</span>
              </TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {(breaches.data ?? []).map((b) => (
              <TableRow key={b.id}>
                {platform && <TableCell className="font-mono text-xs">{scopeLabel(b.societyId)}</TableCell>}
                <TableCell className="tabular-nums">{formatDateTimeIst(b.detectedAt)}</TableCell>
                <TableCell className="max-w-sm whitespace-pre-wrap">{b.summary}</TableCell>
                <TableCell className="tabular-nums">{b.notifiedAt ? formatDateTimeIst(b.notifiedAt) : 'Not yet'}</TableCell>
                <TableCell className="text-right">
                  {!b.notifiedAt && (
                    <Button
                      variant="ghost"
                      size="sm"
                      isLoading={notify.isPending && notify.variables === b.id}
                      onClick={() =>
                        notify.mutate(b.id, {
                          onSuccess: () => toast({ tone: 'success', description: 'Marked as notified.' }),
                          onError: (e) => toast({ tone: 'danger', description: describeApiError(e) }),
                        })
                      }
                    >
                      Mark notified
                    </Button>
                  )}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

function ProcessorSection({ platform }: { platform: boolean }): JSX.Element {
  const { toast } = useToast();
  const processors = useProcessors();
  const record = useRecordProcessor();
  const [societyId, setSocietyId] = useState('');
  const [vendor, setVendor] = useState('');
  const [purpose, setPurpose] = useState('');
  const [errors, setErrors] = useState<{ society?: string; vendor?: string; purpose?: string }>({});

  const submit = (): void => {
    const next: typeof errors = {};
    if (platform && !UUID_PATTERN.test(societyId.trim())) next.society = 'Enter a valid society id.';
    if (!vendor.trim()) next.vendor = 'Enter the vendor name.';
    if (!purpose.trim()) next.purpose = 'Enter what the vendor processes data for.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    record.mutate(
      { societyId: platform ? societyId.trim() : null, vendor: vendor.trim(), purpose: purpose.trim() },
      {
        onSuccess: () => {
          toast({ tone: 'success', description: 'Processor recorded.' });
          setVendor('');
          setPurpose('');
        },
      },
    );
  };

  return (
    <section aria-labelledby="processor-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="processor-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Data processors
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Third parties that process personal data on your behalf, and why.
        </p>
      </div>
      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        {record.isError && <Alert tone="danger">{describeApiError(record.error)}</Alert>}
        {platform && <SocietyIdField value={societyId} onChange={setSocietyId} error={errors.society} />}
        <FormField label="Vendor" error={errors.vendor} required>
          <Input value={vendor} onChange={(e) => setVendor(e.target.value)} />
        </FormField>
        <FormField label="Purpose" error={errors.purpose} required>
          <Input value={purpose} onChange={(e) => setPurpose(e.target.value)} />
        </FormField>
        <div>
          <Button type="submit" isLoading={record.isPending}>
            Add processor
          </Button>
        </div>
      </form>

      {processors.isLoading ? (
        <SkeletonText lines={3} label={'Loading processors\u2026'} />
      ) : processors.isError ? (
        <ErrorState description="We could not load processors." onRetry={() => void processors.refetch()} />
      ) : (processors.data ?? []).length === 0 ? (
        <EmptyState title="No processors recorded" description="Recorded processors appear here." />
      ) : (
        <Table caption="Data processors">
          <TableHead>
            <TableRow>
              {platform && <TableHeaderCell>Society</TableHeaderCell>}
              <TableHeaderCell>Vendor</TableHeaderCell>
              <TableHeaderCell>Purpose</TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {(processors.data ?? []).map((p) => (
              <TableRow key={p.id}>
                {platform && <TableCell className="font-mono text-xs">{scopeLabel(p.societyId)}</TableCell>}
                <TableCell className="font-medium">{p.vendor}</TableCell>
                <TableCell>{p.purpose}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}

function ChildrenSection(): JSX.Element {
  const { toast } = useToast();
  const flags = useChildFlags(true);
  const flag = useFlagChild();
  const unflag = useUnflagChild();
  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [userId, setUserId] = useState('');
  const [handling, setHandling] = useState<ChildDataHandling>('GUARDIAN_CONSENT_REQUIRED');
  const [error, setError] = useState<string | undefined>(undefined);

  useEffect(() => {
    const t = setTimeout(() => setQ(search.trim()), 300);
    return () => clearTimeout(t);
  }, [search]);

  const directory = useResidentDirectory(q, 0);
  const people = directory.data?.content ?? [];
  const nameOf = (id: string): string => {
    const match = people.find((r) => r.userId === id);
    return match ? residentName(match) : 'Member';
  };

  const submit = (): void => {
    if (!userId) {
      setError('Choose a member.');
      return;
    }
    setError(undefined);
    flag.mutate(
      { userId, handling },
      { onSuccess: () => toast({ tone: 'success', description: 'Children\u2019s data flag saved.' }) },
    );
  };

  return (
    <section aria-labelledby="children-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="children-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Children&rsquo;s data
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Flag a member who is a child so their data is handled with guardian consent or restricted processing.
        </p>
      </div>
      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          submit();
        }}
      >
        {flag.isError && <Alert tone="danger">{describeApiError(flag.error)}</Alert>}
        <FormField label="Find a member" description="Search by name or email, then choose from the list.">
          <Input type="search" value={search} onChange={(e) => setSearch(e.target.value)} />
        </FormField>
        <FormField label="Member" error={error} required>
          <Select value={userId} onChange={(e) => setUserId(e.target.value)}>
            <option value="">Choose a member</option>
            {people.map((r) => (
              <option key={r.id} value={r.userId}>
                {residentName(r)}
                {r.flatIdentifier ? ` (${r.flatIdentifier})` : ''}
              </option>
            ))}
          </Select>
        </FormField>
        <FormField label="Handling" required>
          <Select value={handling} onChange={(e) => setHandling(e.target.value as ChildDataHandling)}>
            {(Object.keys(CHILD_HANDLING_LABELS) as ChildDataHandling[]).map((h) => (
              <option key={h} value={h}>
                {CHILD_HANDLING_LABELS[h]}
              </option>
            ))}
          </Select>
        </FormField>
        <div>
          <Button type="submit" isLoading={flag.isPending}>
            Save flag
          </Button>
        </div>
      </form>

      {flags.isLoading ? (
        <SkeletonText lines={3} label={'Loading flags\u2026'} />
      ) : flags.isError ? (
        <ErrorState description="We could not load children's data flags." onRetry={() => void flags.refetch()} />
      ) : (flags.data ?? []).length === 0 ? (
        <EmptyState title="No members flagged" description="Flagged members appear here." />
      ) : (
        <Table caption="Members flagged as children">
          <TableHead>
            <TableRow>
              <TableHeaderCell>Member</TableHeaderCell>
              <TableHeaderCell>Handling</TableHeaderCell>
              <TableHeaderCell>
                <span className="sr-only">Actions</span>
              </TableHeaderCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {(flags.data ?? []).map((f) => (
              <TableRow key={f.subjectUserId}>
                <TableCell className="font-medium">{nameOf(f.subjectUserId)}</TableCell>
                <TableCell>{CHILD_HANDLING_LABELS[f.handling]}</TableCell>
                <TableCell className="text-right">
                  <Button
                    variant="ghost"
                    size="sm"
                    aria-label={`Remove flag for ${nameOf(f.subjectUserId)}`}
                    isLoading={unflag.isPending && unflag.variables === f.subjectUserId}
                    onClick={() =>
                      unflag.mutate(f.subjectUserId, {
                        onSuccess: () => toast({ tone: 'success', description: 'Flag removed.' }),
                        onError: (e) => toast({ tone: 'danger', description: describeApiError(e) }),
                      })
                    }
                  >
                    Remove flag
                  </Button>
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      )}
    </section>
  );
}
