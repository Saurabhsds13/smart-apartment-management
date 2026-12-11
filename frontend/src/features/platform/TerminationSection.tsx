import { useState } from 'react';
import { Alert, Button, FormField, Input, Textarea, useToast } from '@/components/ui';
import { describeApiError } from '@/lib';
import { type DeletionResult, useDeleteSociety, useExportSociety } from '@/features/compliance/api';
import { reasonSchema, societyIdSchema } from './schemas';

/**
 * Tenant termination (Req 25.9), Platform_Admin only. The society must already be suspended: the
 * server rejects export and deletion of an active society. Export first; deletion is irreversible
 * and also needs the explicit acknowledgement that the export was taken. A reason is required and
 * audited. The server authorizes and validates everything again.
 */
export function TerminationSection(): JSX.Element {
  const { toast } = useToast();
  const exporter = useExportSociety();
  const deleter = useDeleteSociety();
  const [societyId, setSocietyId] = useState('');
  const [reason, setReason] = useState('');
  const [acknowledged, setAcknowledged] = useState(false);
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [errors, setErrors] = useState<{ id?: string; reason?: string }>({});
  const [deleted, setDeleted] = useState<DeletionResult | null>(null);

  const validate = (): { id: string; reason: string } | null => {
    const id = societyIdSchema.safeParse(societyId);
    const why = reasonSchema.safeParse(reason);
    const next: typeof errors = {};
    if (!id.success) next.id = id.error.issues[0]?.message ?? 'Enter a society id.';
    if (!why.success) next.reason = why.error.issues[0]?.message ?? 'Enter a reason.';
    setErrors(next);
    return id.success && why.success ? { id: id.data, reason: why.data } : null;
  };

  const doExport = (): void => {
    const input = validate();
    if (!input) return;
    setDeleted(null);
    exporter.mutate(input, {
      onSuccess: (data) => {
        const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
        const a = document.createElement('a');
        a.href = url;
        a.download = `society-${input.id}-export.json`;
        a.click();
        URL.revokeObjectURL(url);
        toast({ tone: 'success', description: 'Export downloaded. Keep it safe: it contains personal data.' });
      },
    });
  };

  const doDelete = (): void => {
    const input = validate();
    if (!input) return;
    deleter.mutate(input, {
      onSuccess: (result) => {
        setDeleted(result);
        setConfirmingDelete(false);
        setAcknowledged(false);
        toast({ tone: 'success', description: 'Society data deleted.' });
      },
      onError: () => setConfirmingDelete(false),
    });
  };

  const error = exporter.error ?? deleter.error;

  return (
    <section aria-labelledby="termination-heading" className="flex flex-col gap-4">
      <div>
        <h2 id="termination-heading" className="text-lg font-semibold text-[var(--color-text-primary)]">
          Tenant termination
        </h2>
        <p className="mt-1 text-sm text-[var(--color-text-secondary)]">
          Export and then permanently delete a society&rsquo;s data once its tenancy has ended. The society must be
          suspended first.
        </p>
      </div>

      {error ? <Alert tone="danger">{describeApiError(error)}</Alert> : null}
      {deleted && (
        <Alert tone="success" title="Society data deleted">
          <ul className="list-disc pl-5">
            {Object.entries(deleted.deletedBySection).map(([section, count]) => (
              <li key={section}>
                {section}: {count}
              </li>
            ))}
          </ul>
        </Alert>
      )}

      <div className="flex max-w-xl flex-col gap-4">
        <FormField label="Society id" error={errors.id} required>
          <Input
            value={societyId}
            onChange={(e) => setSocietyId(e.target.value)}
            placeholder="00000000-0000-0000-0000-000000000000"
          />
        </FormField>
        <FormField label="Reason" description="Recorded in the audit log." error={errors.reason} required>
          <Textarea rows={2} value={reason} onChange={(e) => setReason(e.target.value)} />
        </FormField>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={doExport} isLoading={exporter.isPending}>
            Export society data
          </Button>
          <Button variant="danger" onClick={() => setConfirmingDelete(true)} disabled={deleter.isPending}>
            Delete society data
          </Button>
        </div>

        {confirmingDelete && (
          <div role="group" aria-label="Confirm deletion" className="flex flex-col gap-3 rounded-lg border border-[var(--color-danger-500)] p-4">
            <Alert tone="warning">
              Deletion is permanent and cannot be undone. Financial and audit records covered by retention rules are
              handled by the server.
            </Alert>
            <label className="flex items-start gap-2 text-sm">
              <input
                type="checkbox"
                className="mt-0.5 h-4 w-4 accent-[var(--color-accent)]"
                checked={acknowledged}
                onChange={(e) => setAcknowledged(e.target.checked)}
              />
              <span>I have exported this society&rsquo;s data and stored it safely.</span>
            </label>
            <div className="flex gap-2">
              <Button variant="secondary" onClick={() => setConfirmingDelete(false)} disabled={deleter.isPending}>
                Cancel
              </Button>
              <Button variant="danger" onClick={doDelete} disabled={!acknowledged} isLoading={deleter.isPending}>
                Permanently delete
              </Button>
            </div>
          </div>
        )}
      </div>
    </section>
  );
}
