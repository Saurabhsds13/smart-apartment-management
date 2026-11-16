import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient } from '@/lib';
import type { Page } from '@/features/property/api';

/**
 * Mirrors the backend payments enums and views (Req 9.1-9.6). The server serializes a
 * BigDecimal as a JSON number or string; we accept either and format with the money helpers.
 */
export type Decimal = string | number;

/** How the payer handed the money over. The API serializes the enum by name (upper-case). */
export type PaymentMethod = 'CASH' | 'CHEQUE' | 'BANK_TRANSFER' | 'UPI' | 'OTHER';

/** The single verification state of the MVP: entered by hand, never gateway-verified (Req 9.4, BR7). */
export type PaymentVerification = 'MANUAL';

/** The lower-case codes the POST body expects (Req 9.4). */
export type PaymentMethodCode = 'cash' | 'cheque' | 'bank_transfer' | 'upi' | 'other';

export const PAYMENT_METHODS: ReadonlyArray<PaymentMethodCode> = [
  'cash',
  'cheque',
  'bank_transfer',
  'upi',
  'other',
];

/** Labels shown wherever a method appears, so meaning never relies on a code alone (Req 19.1). */
export const PAYMENT_METHOD_LABELS: Readonly<Record<PaymentMethodCode, string>> = {
  cash: 'Cash',
  cheque: 'Cheque',
  bank_transfer: 'Bank transfer',
  upi: 'UPI',
  other: 'Other',
};

/** The API returns the method as the enum name; map it to a readable label. */
export function methodLabel(method: PaymentMethod | PaymentMethodCode): string {
  const code = method.toLowerCase() as PaymentMethodCode;
  return PAYMENT_METHOD_LABELS[code] ?? method;
}

/** The part of a receipt (or a credit allocation) applied to one invoice (Req 9.1, 9.6). */
export interface ReceiptAllocation {
  invoiceId: string;
  /** The invoice's billing period as "YYYY-MM". */
  billingPeriod: string;
  amount: Decimal;
}

/** One receipt in a list (Req 9.1). */
export interface ReceiptSummary {
  id: string;
  flatId: string;
  flatIdentifier: string | null;
  buildingName: string | null;
  externalReference: string;
  amount: Decimal;
  receivedOn: string;
  method: PaymentMethod;
  verification: PaymentVerification;
  createdAt: string;
}

/** A full receipt with its allocations (Req 9.1, 9.5). */
export interface Receipt {
  id: string;
  flatId: string;
  flatIdentifier: string | null;
  buildingName: string | null;
  externalReference: string;
  amount: Decimal;
  receivedOn: string;
  method: PaymentMethod;
  verification: PaymentVerification;
  notes: string | null;
  allocations: ReceiptAllocation[];
  allocatedAmount: Decimal;
  unallocatedAmount: Decimal;
  creditedAmount: Decimal;
  recordedByUserId: string;
  createdAt: string;
}

/** Body of POST /payments. Amounts are sent as decimal strings to preserve precision (Req 22.x). */
export interface RecordPaymentRequest {
  flatId: string;
  externalReference: string;
  amount: string;
  receivedOn: string;
  method: PaymentMethodCode;
  invoiceIds?: string[];
  notes?: string;
}

/** A flat's unallocated account-credit balance (Req 9.5, 9.6). */
export interface Credit {
  creditId: string | null;
  flatId: string;
  flatIdentifier: string | null;
  buildingName: string | null;
  balance: Decimal;
  updatedAt: string;
}

/** Outcome of a credit allocation (Req 9.6). */
export interface CreditAllocationResult {
  creditId: string;
  flatId: string;
  allocations: ReceiptAllocation[];
  allocatedAmount: Decimal;
  remainingBalance: Decimal;
}

/** Body of POST /credits/allocate; invoice selection is optional (defaults to all open invoices). */
export interface AllocateCreditRequest {
  flatId: string;
  invoiceIds?: string[];
}

export const PAYMENTS_PAGE_SIZE = 20;

// No society id in keys: scope comes from the server session (Req 1.2, BR1).
export const paymentKeys = {
  all: ['payments'] as const,
  list: (flatId: string, from: string, to: string, page: number) =>
    ['payments', 'list', flatId, from, to, page] as const,
  detail: (id: string) => ['payments', 'detail', id] as const,
  credits: ['credits'] as const,
  creditList: (flatId: string, page: number) => ['credits', 'list', flatId, page] as const,
};

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'] as const;

/** "2024-05" -> "May 2024"; anything else is returned unchanged. */
export function periodLabel(period: string | null | undefined): string {
  if (!period) return '\u2014';
  const m = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(period);
  return m ? `${MONTHS[Number(m[2]) - 1]} ${m[1]}` : period;
}

/** "2024-05-01" -> "01 May 2024" without any time-zone shift (a LocalDate has no zone). */
export function dateLabel(date: string | null | undefined): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date ?? '');
  return m ? `${m[3]} ${MONTHS[Number(m[2]) - 1] ?? m[2]} ${m[1]}` : '\u2014';
}

/** Today as "YYYY-MM-DD" in IST, the society's business time zone (Req 23.2). */
export function todayIst(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now);
}

/** "Tower A \u00B7 A-101", or just the identifier when there is no building. */
export function flatName(building: string | null, identifier: string | null): string {
  if (!identifier) return '\u2014';
  return building ? `${building} \u00B7 ${identifier}` : identifier;
}

export function useReceipts(flatId: string, from: string, to: string, page: number, enabled = true) {
  return useQuery({
    queryKey: paymentKeys.list(flatId, from, to, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<ReceiptSummary>>('/payments', {
        query: {
          flatId: flatId || undefined,
          from: from || undefined,
          to: to || undefined,
          page,
          size: PAYMENTS_PAGE_SIZE,
        },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useReceipt(id: string, enabled = true) {
  return useQuery({
    queryKey: paymentKeys.detail(id),
    queryFn: ({ signal }) => apiClient.get<Receipt>(`/payments/${encodeURIComponent(id)}`, { signal }),
    enabled,
  });
}

export function useRecordPayment() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: RecordPaymentRequest) => apiClient.post<Receipt>('/payments', input),
    onSuccess: (receipt) => {
      qc.setQueryData(paymentKeys.detail(receipt.id), receipt);
      void qc.invalidateQueries({ queryKey: paymentKeys.all });
      void qc.invalidateQueries({ queryKey: paymentKeys.credits });
      // Recording a payment moves invoice balances; refresh collection status too.
      void qc.invalidateQueries({ queryKey: ['collection-status'] });
    },
  });
}

export function useCredits(flatId: string, page: number, enabled = true) {
  return useQuery({
    queryKey: paymentKeys.creditList(flatId, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<Credit>>('/credits', {
        query: { flatId: flatId || undefined, page, size: PAYMENTS_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useAllocateCredit() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: AllocateCreditRequest) =>
      apiClient.post<CreditAllocationResult>('/credits/allocate', input),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: paymentKeys.credits });
      void qc.invalidateQueries({ queryKey: paymentKeys.all });
      void qc.invalidateQueries({ queryKey: ['collection-status'] });
    },
  });
}
