import { z } from 'zod';
import { POSITIVE_AMOUNT_PATTERN, normalizeDecimal, toPaise } from '@/lib';
import { PAYMENT_METHODS, todayIst, type PaymentMethodCode, type RecordPaymentRequest } from './api';

export const REFERENCE_MAX = 100;
export const NOTES_MAX = 500;

const AMOUNT_FORMAT = 'Enter an amount with at most 2 decimal places, e.g. 1500 or 1500.50.';

/** A valid calendar date in "YYYY-MM-DD" form (no month/day overflow). */
function isRealDate(text: string): boolean {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
  if (!m) return false;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const dt = new Date(Date.UTC(y, mo - 1, d));
  return dt.getUTCFullYear() === y && dt.getUTCMonth() === mo - 1 && dt.getUTCDate() === d;
}

/**
 * Mirrors the server's record-payment rules (Req 9.1-9.4, BR3): a 1-100 char external reference,
 * a positive whole-paisa amount, a non-future received date in IST, a known method, and optional
 * notes up to 500 chars. The server stays authoritative; its field errors are mapped back too.
 */
export const paymentFields = z.object({
  buildingId: z.string().trim(),
  flatId: z.string().trim(),
  externalReference: z.string().trim(),
  amount: z.string().trim(),
  receivedOn: z.string().trim(),
  method: z.enum(PAYMENT_METHODS as unknown as [string, ...string[]]) as unknown as z.ZodType<PaymentMethodCode>,
  notes: z.string().trim(),
});

export type PaymentFormValues = z.infer<typeof paymentFields>;

function checkPayment(v: PaymentFormValues, ctx: z.RefinementCtx): void {
  const add = (path: string, message: string): void =>
    ctx.addIssue({ code: z.ZodIssueCode.custom, path: [path], message });

  if (v.flatId === '') add('flatId', 'Choose the flat that paid.');

  if (v.externalReference === '') add('externalReference', 'Enter the payment reference.');
  else if (v.externalReference.length > REFERENCE_MAX) add('externalReference', 'Use 100 characters or fewer.');

  if (v.amount === '') add('amount', 'Enter an amount.');
  else if (!POSITIVE_AMOUNT_PATTERN.test(v.amount)) add('amount', AMOUNT_FORMAT);
  else if ((toPaise(v.amount) ?? 0n) <= 0n) add('amount', 'Amount must be greater than zero.');

  if (v.receivedOn === '') add('receivedOn', 'Choose the date the payment was received.');
  else if (!isRealDate(v.receivedOn)) add('receivedOn', 'Enter a valid date.');
  else if (v.receivedOn > todayIst()) add('receivedOn', 'The date received cannot be in the future.');

  if (v.notes.length > NOTES_MAX) add('notes', 'Use 500 characters or fewer.');
}

export const paymentSchema = paymentFields.superRefine(checkPayment);

export const EMPTY_PAYMENT: PaymentFormValues = {
  buildingId: '',
  flatId: '',
  externalReference: '',
  amount: '',
  receivedOn: '',
  method: 'bank_transfer',
  notes: '',
};

/** Builds the POST body from validated form text; the amount is sent as a two-decimal string. */
export function toPaymentRequest(v: PaymentFormValues): RecordPaymentRequest {
  const body: RecordPaymentRequest = {
    flatId: v.flatId,
    externalReference: v.externalReference,
    amount: normalizeDecimal(v.amount) ?? v.amount,
    receivedOn: v.receivedOn,
    method: v.method,
  };
  const notes = v.notes.trim();
  if (notes !== '') {
    body.notes = notes;
  }
  // invoiceIds is intentionally omitted so the server auto-allocates oldest-first (Req 9.5, BR4).
  return body;
}
