import { describe, expect, it } from 'vitest';
import { adjustmentText, discountText } from './BillingParts';
import { currentPeriodIst, dateLabel, periodLabel, toVersionRequest } from './api';
import { EMPTY_VERSION, createRuleSchema, periodSchema, versionSchema, type VersionFormValues } from './schemas';

const base: VersionFormValues = { ...EMPTY_VERSION, amount: '1500', effectiveFrom: '2024-06-01' };

function fieldErrors(values: Partial<VersionFormValues>): Record<string, string> {
  const result = versionSchema.safeParse({ ...base, ...values });
  const out: Record<string, string> = {};
  if (!result.success) {
    for (const issue of result.error.issues) out[issue.path.join('.')] ??= issue.message;
  }
  return out;
}

describe('versionSchema (Req 8.2, 8.3)', () => {
  it('accepts a plain valid version', () => {
    expect(fieldErrors({})).toEqual({});
    expect(fieldErrors({ amount: '1500.50' })).toEqual({});
  });

  it('requires a positive amount with at most two decimals', () => {
    expect(fieldErrors({ amount: '' }).amount).toBe('Enter an amount.');
    expect(fieldErrors({ amount: '0' }).amount).toBe('Amount must be greater than zero.');
    expect(fieldErrors({ amount: '0.00' }).amount).toBe('Amount must be greater than zero.');
    expect(fieldErrors({ amount: '-5' }).amount).toMatch(/at most 2 decimal places/);
    expect(fieldErrors({ amount: '10.123' }).amount).toMatch(/at most 2 decimal places/);
    expect(fieldErrors({ amount: '1e3' }).amount).toMatch(/at most 2 decimal places/);
  });

  it('requires a real effective date', () => {
    expect(fieldErrors({ effectiveFrom: '' }).effectiveFrom).toBe('Choose the date this version takes effect.');
    expect(fieldErrors({ effectiveFrom: '2024-02-30' }).effectiveFrom).toBe('Enter a valid date.');
  });

  it('limits a percentage discount to 100 but allows a larger fixed discount', () => {
    const percent = { discountType: 'PERCENT' as const, adjustmentReason: 'Early payment' };
    expect(fieldErrors({ ...percent, discountValue: '100' })).toEqual({});
    expect(fieldErrors({ ...percent, discountValue: '100.01' }).discountValue).toBe('A percentage discount must be 100 or less.');
    expect(fieldErrors({ ...percent, discountType: 'FIXED', discountValue: '250' })).toEqual({});
    expect(fieldErrors({ ...percent, discountValue: '0' }).discountValue).toBe('Discount must be greater than zero.');
    expect(fieldErrors({ ...percent, discountValue: '' }).discountValue).toBe('Enter the discount value.');
  });

  it('requires a discount type when a discount value is entered', () => {
    expect(fieldErrors({ discountValue: '10' }).discountType).toMatch(/Choose a discount type/);
  });

  it('accepts signed adjustments but rejects zero and bad formats', () => {
    const reason = { adjustmentReason: 'Waiver' };
    expect(fieldErrors({ ...reason, adjustmentAmount: '-200' })).toEqual({});
    expect(fieldErrors({ ...reason, adjustmentAmount: '200.5' })).toEqual({});
    expect(fieldErrors({ ...reason, adjustmentAmount: '0' }).adjustmentAmount).toBe('An adjustment must not be zero.');
    expect(fieldErrors({ ...reason, adjustmentAmount: '+5' }).adjustmentAmount).toMatch(/Enter an amount such as/);
  });

  it('requires a reason of 1-500 characters iff a discount or adjustment is present', () => {
    expect(fieldErrors({ adjustmentAmount: '100' }).adjustmentReason).toBe('Give a reason for the discount or adjustment.');
    expect(fieldErrors({ adjustmentAmount: '100', adjustmentReason: 'x'.repeat(500) })).toEqual({});
    expect(fieldErrors({ adjustmentAmount: '100', adjustmentReason: 'x'.repeat(501) }).adjustmentReason).toBe(
      'Use 500 characters or fewer.',
    );
    expect(fieldErrors({ adjustmentReason: 'Orphan reason' }).adjustmentReason).toMatch(/applies only with a discount/);
  });
});

describe('createRuleSchema', () => {
  it('requires a name of 1-100 characters', () => {
    const run = (name: string) => createRuleSchema.safeParse({ ...base, name }).success;
    expect(run('')).toBe(false);
    expect(run('   ')).toBe(false);
    expect(run('x'.repeat(100))).toBe(true);
    expect(run('x'.repeat(101))).toBe(false);
  });
});

describe('toVersionRequest', () => {
  it('sends amounts as two-decimal strings and nulls the optional fields', () => {
    expect(toVersionRequest(base)).toEqual({
      computationType: 'FIXED_PER_UNIT',
      amount: '1500.00',
      effectiveFrom: '2024-06-01',
      discountType: null,
      discountValue: null,
      adjustmentAmount: null,
      adjustmentReason: null,
    });
  });

  it('includes discount, signed adjustment, and the trimmed reason together', () => {
    expect(
      toVersionRequest({
        ...base,
        computationType: 'AREA_BASED',
        amount: '12.5',
        discountType: 'PERCENT',
        discountValue: '10',
        adjustmentAmount: '-200',
        adjustmentReason: 'Goodwill',
      }),
    ).toEqual({
      computationType: 'AREA_BASED',
      amount: '12.50',
      effectiveFrom: '2024-06-01',
      discountType: 'PERCENT',
      discountValue: '10.00',
      adjustmentAmount: '-200.00',
      adjustmentReason: 'Goodwill',
    });
  });
});

describe('billing display helpers', () => {
  it('validates and labels billing periods', () => {
    expect(periodSchema.safeParse('2024-05').success).toBe(true);
    expect(periodSchema.safeParse('2024-13').success).toBe(false);
    expect(periodSchema.safeParse('').success).toBe(false);
    expect(periodLabel('2024-05')).toBe('May 2024');
    expect(periodLabel(null)).toBe('All periods');
    expect(dateLabel('2024-04-01')).toBe('01 Apr 2024');
    expect(currentPeriodIst(new Date('2024-05-31T20:00:00Z'))).toBe('2024-06');
  });

  it('describes discounts and adjustments in text', () => {
    expect(discountText({ discountType: 'PERCENT', discountValue: 10 })).toBe('10% discount');
    expect(discountText({ discountType: 'FIXED', discountValue: 2500000 })).toBe('\u20B925,00,000.00 discount');
    expect(discountText({ discountType: null, discountValue: null })).toBe('\u2014');
    expect(adjustmentText({ adjustmentAmount: -200 })).toBe('\u2212\u20B9200.00 deducted');
    expect(adjustmentText({ adjustmentAmount: 200 })).toBe('+\u20B9200.00 added');
  });
});
