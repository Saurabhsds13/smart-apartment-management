import { z } from 'zod';
import { POSITIVE_AMOUNT_PATTERN, SIGNED_AMOUNT_PATTERN, toPaise } from '@/lib';
import { COMPUTATION_TYPES } from './api';

export const NAME_MAX = 100;
export const REASON_MAX = 500;

const AMOUNT_FORMAT = 'Enter an amount with at most 2 decimal places, e.g. 1500 or 1500.50.';

/** Mirrors the server version rules (Req 8.2, 8.3; RD5): amount > 0 in whole paisa, percent <= 100, reason iff discount/adjustment. */
export const versionFields = z.object({
  computationType: z.enum(COMPUTATION_TYPES as unknown as [string, ...string[]], {
    errorMap: () => ({ message: 'Choose how the charge is computed.' }),
  }) as unknown as z.ZodType<(typeof COMPUTATION_TYPES)[number]>,
  amount: z.string().trim(),
  effectiveFrom: z.string().trim(),
  discountType: z.enum(['', 'PERCENT', 'FIXED']),
  discountValue: z.string().trim(),
  adjustmentAmount: z.string().trim(),
  adjustmentReason: z.string().trim(),
});

export type VersionFormValues = z.infer<typeof versionFields>;

function isRealDate(text: string): boolean {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const dt = new Date(Date.UTC(y, mo - 1, d));
  return dt.getUTCFullYear() === y && dt.getUTCMonth() === mo - 1 && dt.getUTCDate() === d;
}

function checkVersion(v: VersionFormValues, ctx: z.RefinementCtx): void {
  const add = (path: string, message: string): void =>
    ctx.addIssue({ code: z.ZodIssueCode.custom, path: [path], message });

  if (v.amount === '') add('amount', 'Enter an amount.');
  else if (!POSITIVE_AMOUNT_PATTERN.test(v.amount)) add('amount', AMOUNT_FORMAT);
  else if ((toPaise(v.amount) ?? 0n) <= 0n) add('amount', 'Amount must be greater than zero.');

  if (v.effectiveFrom === '') add('effectiveFrom', 'Choose the date this version takes effect.');
  else if (!isRealDate(v.effectiveFrom)) add('effectiveFrom', 'Enter a valid date.');

  const hasDiscount = v.discountType !== '';
  if (hasDiscount) {
    if (v.discountValue === '') add('discountValue', 'Enter the discount value.');
    else if (!POSITIVE_AMOUNT_PATTERN.test(v.discountValue)) add('discountValue', AMOUNT_FORMAT);
    else {
      const paise = toPaise(v.discountValue) ?? 0n;
      if (paise <= 0n) add('discountValue', 'Discount must be greater than zero.');
      else if (v.discountType === 'PERCENT' && paise > 10000n) add('discountValue', 'A percentage discount must be 100 or less.');
    }
  } else if (v.discountValue !== '') {
    add('discountType', 'Choose a discount type, or clear the discount value.');
  }

  const hasAdjustment = v.adjustmentAmount !== '';
  if (hasAdjustment) {
    if (!SIGNED_AMOUNT_PATTERN.test(v.adjustmentAmount)) {
      add('adjustmentAmount', 'Enter an amount such as 200 (added) or -200 (deducted), at most 2 decimals.');
    } else if ((toPaise(v.adjustmentAmount) ?? 0n) === 0n) {
      add('adjustmentAmount', 'An adjustment must not be zero.');
    }
  }

  if (hasDiscount || hasAdjustment) {
    if (v.adjustmentReason === '') add('adjustmentReason', 'Give a reason for the discount or adjustment.');
    else if (v.adjustmentReason.length > REASON_MAX) add('adjustmentReason', 'Use 500 characters or fewer.');
  } else if (v.adjustmentReason !== '') {
    add('adjustmentReason', 'A reason applies only with a discount or adjustment. Clear it or add one.');
  }
}

export const versionSchema = versionFields.superRefine(checkVersion);

export const createRuleSchema = versionFields
  .extend({ name: z.string().trim().min(1, 'Enter a rule name.').max(NAME_MAX, 'Use 100 characters or fewer.') })
  .superRefine(checkVersion);
export type CreateRuleFormValues = z.infer<typeof createRuleSchema>;

export const renameRuleSchema = z.object({
  name: z.string().trim().min(1, 'Enter a rule name.').max(NAME_MAX, 'Use 100 characters or fewer.'),
});
export type RenameRuleFormValues = z.infer<typeof renameRuleSchema>;

export const EMPTY_VERSION: VersionFormValues = {
  computationType: 'FIXED_PER_UNIT',
  amount: '',
  effectiveFrom: '',
  discountType: '',
  discountValue: '',
  adjustmentAmount: '',
  adjustmentReason: '',
};

/** Billing period input: a month in the form YYYY-MM (Req 8.5). */
export const periodSchema = z
  .string()
  .trim()
  .regex(/^\d{4}-(0[1-9]|1[0-2])$/, 'Choose a billing month.');

export const runSchema = z.object({ billingPeriod: periodSchema });
export type RunFormValues = z.infer<typeof runSchema>;
