import type { FieldErrors, UseFormRegister } from 'react-hook-form';
import { FormField, Input, Select, Textarea } from '@/components/ui';
import {
  AMOUNT_LABELS,
  COMPUTATION_HELP,
  COMPUTATION_LABELS,
  COMPUTATION_TYPES,
  DISCOUNT_LABELS,
  type ComputationType,
} from './api';
import { REASON_MAX, type VersionFormValues } from './schemas';

/**
 * The version fields shared by "Create rule" and "Add version" (Req 8.1-8.3): computation type
 * with type-specific help, amount, effective date, optional discount and signed adjustment,
 * and a reason that is required exactly when a discount or adjustment is entered.
 */
export function VersionFields({
  register,
  errors,
  computationType,
  hasDiscount,
  hasAdjustment,
  reasonLength,
}: {
  register: UseFormRegister<VersionFormValues>;
  errors: FieldErrors<VersionFormValues>;
  computationType: ComputationType;
  hasDiscount: boolean;
  hasAdjustment: boolean;
  reasonLength: number;
}): JSX.Element {
  const reasonRequired = hasDiscount || hasAdjustment;
  return (
    <>
      <FormField
        label="Computation type"
        description={COMPUTATION_HELP[computationType]}
        error={errors.computationType?.message}
        required
      >
        <Select {...register('computationType')}>
          {COMPUTATION_TYPES.map((t) => (
            <option key={t} value={t}>
              {COMPUTATION_LABELS[t]}
            </option>
          ))}
        </Select>
      </FormField>

      <div className="grid gap-4 sm:grid-cols-2">
        <FormField label={AMOUNT_LABELS[computationType]} error={errors.amount?.message} required>
          <Input inputMode="decimal" autoComplete="off" placeholder="e.g. 1500.00" {...register('amount')} />
        </FormField>
        <FormField
          label="Effective from"
          description="Billing uses the version in effect for the period."
          error={errors.effectiveFrom?.message}
          required
        >
          <Input type="date" {...register('effectiveFrom')} />
        </FormField>
      </div>

      <fieldset className="grid gap-4 rounded-md border border-[var(--color-border)] p-4 sm:grid-cols-2">
        <legend className="px-1 text-sm font-medium text-[var(--color-text-primary)]">
          Discount and adjustment (optional)
        </legend>
        <FormField label="Discount type" error={errors.discountType?.message}>
          <Select {...register('discountType')}>
            <option value="">No discount</option>
            <option value="PERCENT">{DISCOUNT_LABELS.PERCENT}</option>
            <option value="FIXED">{DISCOUNT_LABELS.FIXED}</option>
          </Select>
        </FormField>
        <FormField
          label="Discount value"
          description="A percentage (up to 100) or a rupee amount, matching the type."
          error={errors.discountValue?.message}
        >
          <Input inputMode="decimal" autoComplete="off" {...register('discountValue')} />
        </FormField>
        <FormField
          label={'Adjustment (\u20B9)'}
          description="Positive adds, negative deducts, e.g. 200 or -200."
          error={errors.adjustmentAmount?.message}
          className="sm:col-span-2"
        >
          <Input inputMode="decimal" autoComplete="off" {...register('adjustmentAmount')} />
        </FormField>
        <FormField
          label="Reason"
          description={`${reasonLength.toLocaleString('en-IN')} of ${REASON_MAX} characters`}
          error={errors.adjustmentReason?.message}
          required={reasonRequired}
          className="sm:col-span-2"
        >
          <Textarea rows={3} {...register('adjustmentReason')} />
        </FormField>
      </fieldset>
    </>
  );
}
