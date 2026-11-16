import { describe, expect, it } from 'vitest';
import { dateLabel, methodLabel, periodLabel, todayIst } from './api';
import { EMPTY_PAYMENT, paymentSchema, toPaymentRequest, type PaymentFormValues } from './schemas';

const base: PaymentFormValues = {
  ...EMPTY_PAYMENT,
  buildingId: 'b1',
  flatId: 'f1',
  externalReference: 'UPI-12345',
  amount: '1500',
  receivedOn: '2024-05-10',
  method: 'upi',
};

function fieldErrors(values: Partial<PaymentFormValues>): Record<string, string> {
  const result = paymentSchema.safeParse({ ...base, ...values });
  const out: Record<string, string> = {};
  if (!result.success) {
    for (const issue of result.error.issues) out[issue.path.join('.')] ??= issue.message;
  }
  return out;
}

describe('paymentSchema (Req 9.1-9.4)', () => {
  it('accepts a plain valid payment', () => {
    expect(fieldErrors({})).toEqual({});
    expect(fieldErrors({ amount: '1500.50' })).toEqual({});
  });

  it('requires a flat', () => {
    expect(fieldErrors({ flatId: '' }).flatId).toBe('Choose the flat that paid.');
  });

  it('requires an external reference of 1-100 characters', () => {
    expect(fieldErrors({ externalReference: '' }).externalReference).toBe('Enter the payment reference.');
    expect(fieldErrors({ externalReference: 'x'.repeat(100) })).toEqual({});
    expect(fieldErrors({ externalReference: 'x'.repeat(101) }).externalReference).toBe('Use 100 characters or fewer.');
  });

  it('requires a positive amount with at most two decimals', () => {
    expect(fieldErrors({ amount: '' }).amount).toBe('Enter an amount.');
    expect(fieldErrors({ amount: '0' }).amount).toBe('Amount must be greater than zero.');
    expect(fieldErrors({ amount: '0.00' }).amount).toBe('Amount must be greater than zero.');
    expect(fieldErrors({ amount: '-5' }).amount).toMatch(/at most 2 decimal places/);
    expect(fieldErrors({ amount: '10.123' }).amount).toMatch(/at most 2 decimal places/);
    expect(fieldErrors({ amount: '1e3' }).amount).toMatch(/at most 2 decimal places/);
  });

  it('requires a real, non-future received date (IST)', () => {
    expect(fieldErrors({ receivedOn: '' }).receivedOn).toBe('Choose the date the payment was received.');
    expect(fieldErrors({ receivedOn: '2024-02-30' }).receivedOn).toBe('Enter a valid date.');
    // A date one year ahead of today IST is always in the future.
    const next = `${Number(todayIst().slice(0, 4)) + 1}-01-01`;
    expect(fieldErrors({ receivedOn: next }).receivedOn).toBe('The date received cannot be in the future.');
    // Today IST is accepted.
    expect(fieldErrors({ receivedOn: todayIst() })).toEqual({});
  });

  it('limits notes to 500 characters', () => {
    expect(fieldErrors({ notes: 'x'.repeat(500) })).toEqual({});
    expect(fieldErrors({ notes: 'x'.repeat(501) }).notes).toBe('Use 500 characters or fewer.');
  });
});

describe('toPaymentRequest', () => {
  it('sends the amount as a two-decimal string, the method code, and omits invoiceIds and blank notes', () => {
    const body = toPaymentRequest({ ...base, notes: '' });
    expect(body).toEqual({
      flatId: 'f1',
      externalReference: 'UPI-12345',
      amount: '1500.00',
      receivedOn: '2024-05-10',
      method: 'upi',
    });
    expect('invoiceIds' in body).toBe(false);
    expect('notes' in body).toBe(false);
  });

  it('includes trimmed notes when present', () => {
    const body = toPaymentRequest({ ...base, amount: '12.5', notes: '  partial  ' });
    expect(body.amount).toBe('12.50');
    expect(body.notes).toBe('partial');
  });
});

describe('payments display helpers', () => {
  it('labels methods, periods, and dates', () => {
    expect(methodLabel('BANK_TRANSFER')).toBe('Bank transfer');
    expect(methodLabel('UPI')).toBe('UPI');
    expect(methodLabel('cash')).toBe('Cash');
    expect(periodLabel('2024-05')).toBe('May 2024');
    expect(periodLabel(null)).toBe('\u2014');
    expect(dateLabel('2024-05-10')).toBe('10 May 2024');
    expect(dateLabel(null)).toBe('\u2014');
  });

  it('computes today in IST as YYYY-MM-DD', () => {
    // 20:00 UTC on 2024-05-31 is 01:30 IST on 2024-06-01.
    expect(todayIst(new Date('2024-05-31T20:00:00Z'))).toBe('2024-06-01');
  });
});
