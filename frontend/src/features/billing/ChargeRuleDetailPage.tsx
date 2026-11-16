import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Link, useParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/ConfirmDialog';
import { PageHeader } from '@/components/PageHeader';
import {
  Alert,
  Button,
  ErrorState,
  FormField,
  Input,
  SkeletonText,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeaderCell,
  TableRow,
  useToast,
} from '@/components/ui';
import { ApiError, describeApiError, formatDateTimeIst, formatMoney, serverFieldErrors, zodResolver } from '@/lib';
import { useBillingAccess } from './access';
import { COMPUTATION_LABELS, dateLabel, useChargeRule, useUpdateChargeRule, type ChargeRule } from './api';
import { adjustmentText, discountText } from './BillingParts';
import { AddVersionDialog } from './ChargeRuleFormDialog';
import { renameRuleSchema, type RenameRuleFormValues } from './schemas';

/** One charge rule with its append-only version history (Req 8.1, 8.4). */
export function ChargeRuleDetailPage(): JSX.Element {
  const { ruleId = '' } = useParams();
  const { canConfigureRules } = useBillingAccess();
  const rule = useChargeRule(ruleId, canConfigureRules);

  useEffect(() => {
    document.title = 'Charge rule \u00B7 Societix';
  }, []);

  const breadcrumb = (
    <Link to="/billing/charge-rules" className="font-medium text-[var(--color-accent)] hover:underline">
      Charge rules
    </Link>
  );

  if (!canConfigureRules) {
    return (
      <section className="mx-auto max-w-5xl">
        <ErrorState title="No access to charge rules" description="Ask your society administrator if you need it." />
      </section>
    );
  }
  if (rule.isLoading) {
    return (
      <section className="mx-auto max-w-5xl">
        <SkeletonText lines={5} label={'Loading charge rule\u2026'} />
      </section>
    );
  }
  if (rule.isError || !rule.data) {
    const notFound = rule.error instanceof ApiError && rule.error.status === 404;
    return (
      <section className="mx-auto max-w-5xl">
        <div className="mb-4 text-sm">{breadcrumb}</div>
        <ErrorState
          title={notFound ? 'Charge rule not found' : 'Something went wrong'}
          description={notFound ? 'It may have been removed.' : 'We could not load this charge rule.'}
          {...(notFound ? {} : { onRetry: () => void rule.refetch() })}
        />
      </section>
    );
  }
  return <RuleDetail rule={rule.data} breadcrumb={breadcrumb} />;
}

function RuleDetail({ rule, breadcrumb }: { rule: ChargeRule; breadcrumb: JSX.Element }): JSX.Element {
  const { toast } = useToast();
  const update = useUpdateChargeRule(rule.id);
  const [addOpen, setAddOpen] = useState(false);
  const [toggleOpen, setToggleOpen] = useState(false);
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors, isDirty },
  } = useForm<RenameRuleFormValues>({ resolver: zodResolver(renameRuleSchema), defaultValues: { name: rule.name } });

  // Keep the field in step with the saved name (e.g. after a refetch).
  useEffect(() => {
    reset({ name: rule.name });
  }, [rule.name, reset]);

  const rename = handleSubmit(async (values) => {
    try {
      await update.mutateAsync({ name: values.name, active: rule.active });
      toast({ tone: 'success', description: 'Charge rule renamed.' });
    } catch (error) {
      const fields = serverFieldErrors(error);
      if (fields.name) setError('name', { message: fields.name });
      else toast({ tone: 'danger', description: describeApiError(error) });
    }
  });

  const toggleActive = (): void => {
    update.mutate(
      { name: rule.name, active: !rule.active },
      {
        onSuccess: () => {
          setToggleOpen(false);
          toast({
            tone: 'success',
            description: rule.active ? 'Charge rule deactivated.' : 'Charge rule activated.',
          });
        },
        onError: (error) => {
          setToggleOpen(false);
          toast({ tone: 'danger', description: describeApiError(error) });
        },
      },
    );
  };

  const history = [...rule.versions].sort((a, b) => b.effectiveFrom.localeCompare(a.effectiveFrom));
  const currentId = rule.currentVersion?.id;

  return (
    <section aria-labelledby="charge-rule-heading" className="mx-auto max-w-5xl">
      <PageHeader
        headingId="charge-rule-heading"
        breadcrumb={breadcrumb}
        title={rule.name}
        description={`Status: ${rule.active ? 'Active' : 'Inactive'}. Inactive rules are not billed.`}
        actions={
          <>
            <Button variant="secondary" onClick={() => setToggleOpen(true)}>
              {rule.active ? 'Deactivate' : 'Activate'}
            </Button>
            <Button onClick={() => setAddOpen(true)}>Add version</Button>
          </>
        }
      />

      <form onSubmit={rename} noValidate className="mb-6 flex max-w-xl items-end gap-3">
        <FormField label="Rule name" error={errors.name?.message} className="flex-1" required>
          <Input {...register('name')} />
        </FormField>
        <Button type="submit" variant="secondary" disabled={!isDirty} isLoading={update.isPending}>
          Rename
        </Button>
      </form>

      {update.isError && Object.keys(serverFieldErrors(update.error)).length === 0 && (
        <Alert tone="danger" className="mb-4">
          {describeApiError(update.error)}
        </Alert>
      )}

      <h2 className="mb-2 text-base font-semibold text-[var(--color-text-primary)]">Version history</h2>
      <p className="mb-3 text-sm text-[var(--color-text-secondary)]">
        Versions are never edited or removed. Billing uses the version in effect for each period.
      </p>
      <Table caption="Charge rule versions, newest first">
        <TableHead>
          <TableRow>
            <TableHeaderCell>Effective from</TableHeaderCell>
            <TableHeaderCell>Type</TableHeaderCell>
            <TableHeaderCell className="text-right">Amount</TableHeaderCell>
            <TableHeaderCell>Discount</TableHeaderCell>
            <TableHeaderCell>Adjustment</TableHeaderCell>
            <TableHeaderCell>Reason</TableHeaderCell>
            <TableHeaderCell>Added</TableHeaderCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {history.map((v) => (
            <TableRow key={v.id}>
              <TableCell>
                {dateLabel(v.effectiveFrom)}
                {v.id === currentId && <span className="ml-2 text-xs font-medium">(Current)</span>}
              </TableCell>
              <TableCell>{COMPUTATION_LABELS[v.computationType]}</TableCell>
              <TableCell className="text-right tabular-nums">{formatMoney(v.amount)}</TableCell>
              <TableCell>{discountText(v)}</TableCell>
              <TableCell>{adjustmentText(v)}</TableCell>
              <TableCell className="max-w-xs break-words">{v.adjustmentReason ?? '\u2014'}</TableCell>
              <TableCell>
                <time dateTime={v.createdAt}>{formatDateTimeIst(v.createdAt)}</time>
              </TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>

      <AddVersionDialog open={addOpen} onOpenChange={setAddOpen} rule={rule} />
      <ConfirmDialog
        open={toggleOpen}
        onOpenChange={setToggleOpen}
        title={rule.active ? `Deactivate ${rule.name}?` : `Activate ${rule.name}?`}
        description={
          rule.active
            ? 'Inactive rules are skipped in future invoice runs. Existing invoices are not changed.'
            : 'Active rules are included in future invoice runs.'
        }
        confirmLabel={rule.active ? 'Deactivate' : 'Activate'}
        tone="primary"
        isPending={update.isPending}
        onConfirm={toggleActive}
      />
    </section>
  );
}
