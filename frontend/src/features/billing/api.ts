import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiClient, normalizeDecimal } from '@/lib';
import type { Page } from '@/features/property/api';

/** Mirrors the backend billing enums and views (Req 8.1-8.12). */
export type ComputationType = 'EQUAL_PER_UNIT' | 'AREA_BASED' | 'FIXED_PER_UNIT' | 'RECURRING' | 'ONE_TIME';
export type DiscountType = 'PERCENT' | 'FIXED';
export type InvoiceLineType = 'CHARGE' | 'DISCOUNT' | 'ADJUSTMENT_INCREASE' | 'ADJUSTMENT_DECREASE';
export type InvoiceStatus = 'ISSUED' | 'PARTIALLY_PAID' | 'PAID' | 'VOID';
export type CollectionState = 'NOT_BILLED' | 'UNPAID' | 'PARTIALLY_PAID' | 'PAID';

export const COMPUTATION_TYPES: ReadonlyArray<ComputationType> = [
  'EQUAL_PER_UNIT',
  'AREA_BASED',
  'FIXED_PER_UNIT',
  'RECURRING',
  'ONE_TIME',
];

export const COMPUTATION_LABELS: Readonly<Record<ComputationType, string>> = {
  EQUAL_PER_UNIT: 'Equal split per flat',
  AREA_BASED: 'Area based',
  FIXED_PER_UNIT: 'Fixed per flat',
  RECURRING: 'Recurring',
  ONE_TIME: 'One time',
};

/** Plain-language explanation of what "amount" means for each computation type. */
export const COMPUTATION_HELP: Readonly<Record<ComputationType, string>> = {
  EQUAL_PER_UNIT: 'The amount is the society total, split equally across all applicable flats.',
  AREA_BASED: 'The amount is a rate per sq ft, multiplied by each flat\u2019s area. Flats without an area block the run.',
  FIXED_PER_UNIT: 'The amount is charged in full to every applicable flat.',
  RECURRING: 'The amount is charged every billing period while this version is in effect.',
  ONE_TIME: 'The amount is charged once, in the billing period this version takes effect.',
};

export const AMOUNT_LABELS: Readonly<Record<ComputationType, string>> = {
  EQUAL_PER_UNIT: 'Society total (\u20B9)',
  AREA_BASED: 'Rate per sq ft (\u20B9)',
  FIXED_PER_UNIT: 'Amount per flat (\u20B9)',
  RECURRING: 'Amount per period (\u20B9)',
  ONE_TIME: 'One-time amount (\u20B9)',
};

export const DISCOUNT_LABELS: Readonly<Record<DiscountType, string>> = {
  PERCENT: 'Percent',
  FIXED: 'Fixed amount',
};

export const LINE_TYPE_LABELS: Readonly<Record<InvoiceLineType, string>> = {
  CHARGE: 'Charge',
  DISCOUNT: 'Discount (deducted)',
  ADJUSTMENT_INCREASE: 'Adjustment (added)',
  ADJUSTMENT_DECREASE: 'Adjustment (deducted)',
};

export const INVOICE_STATUS_LABELS: Readonly<Record<InvoiceStatus, string>> = {
  ISSUED: 'Issued',
  PARTIALLY_PAID: 'Partially paid',
  PAID: 'Paid',
  VOID: 'Void',
};

export const COLLECTION_STATE_LABELS: Readonly<Record<CollectionState, string>> = {
  NOT_BILLED: 'Not billed',
  UNPAID: 'Unpaid',
  PARTIALLY_PAID: 'Partially paid',
  PAID: 'Paid',
};

/** True for line types that reduce the invoice total. */
export function isDeduction(type: InvoiceLineType): boolean {
  return type === 'DISCOUNT' || type === 'ADJUSTMENT_DECREASE';
}

/** The API serializes BigDecimal as a JSON number; accept either and keep it a decimal. */
export type Decimal = string | number;

export interface ChargeRuleVersion {
  id: string;
  chargeRuleId: string;
  computationType: ComputationType;
  amount: Decimal;
  params: Record<string, unknown> | null;
  effectiveFrom: string;
  discountType: DiscountType | null;
  discountValue: Decimal | null;
  adjustmentAmount: Decimal | null;
  adjustmentReason: string | null;
  createdAt: string;
}

export interface ChargeRule {
  id: string;
  name: string;
  active: boolean;
  currentVersion: ChargeRuleVersion | null;
  versions: ChargeRuleVersion[];
  createdAt: string;
}

/** Body of a version (POST /charge-rules/{id}/versions, and nested in create). Amounts are decimal strings. */
export interface ChargeRuleVersionRequest {
  computationType: ComputationType;
  amount: string;
  effectiveFrom: string;
  discountType: DiscountType | null;
  discountValue: string | null;
  adjustmentAmount: string | null;
  adjustmentReason: string | null;
}

export interface CreateChargeRuleRequest {
  name: string;
  version: ChargeRuleVersionRequest;
}

export interface UpdateChargeRuleRequest {
  name: string;
  active: boolean;
}

export interface SkippedFlat {
  flatId: string;
  flatIdentifier: string;
  reason: 'NO_CHARGE_RULE_IN_EFFECT';
}

export interface InvoiceRunResult {
  billingPeriod: string;
  outcome: 'GENERATED' | 'NO_APPLICABLE_FLATS';
  flatCount: number;
  invoiceCount: number;
  totalAmount: Decimal;
  skippedFlats: SkippedFlat[];
}

export interface InvoiceSummary {
  id: string;
  flatId: string;
  flatIdentifier: string;
  buildingName: string | null;
  billingPeriod: string;
  total: Decimal;
  status: InvoiceStatus;
  createdAt: string;
}

export interface InvoiceLine {
  id: string;
  lineNo: number;
  lineType: InvoiceLineType;
  description: string;
  amount: Decimal;
  ruleVersionId: string | null;
}

export interface Invoice extends InvoiceSummary {
  lines: InvoiceLine[];
  version: number;
}

export interface FlatCollection {
  flatId: string;
  flatIdentifier: string;
  buildingName: string | null;
  invoiced: Decimal;
  paid: Decimal;
  outstanding: Decimal;
  invoiceCount: number;
  status: CollectionState;
}

export interface CollectionStatus {
  billingPeriod: string | null;
  flatCount: number;
  totalInvoiced: Decimal;
  totalPaid: Decimal;
  totalOutstanding: Decimal;
  flats: Page<FlatCollection>;
}

export const BILLING_PAGE_SIZE = 20;

// No society id in keys: scope comes from the server session (Req 1.2, BR1).
export const billingKeys = {
  rules: ['charge-rules'] as const,
  ruleList: (page: number) => ['charge-rules', 'list', page] as const,
  rule: (id: string) => ['charge-rules', 'detail', id] as const,
  invoices: ['invoices'] as const,
  invoiceList: (period: string, flatId: string, page: number) => ['invoices', 'list', period, flatId, page] as const,
  invoice: (id: string) => ['invoices', 'detail', id] as const,
  collection: ['collection-status'] as const,
};

/** Builds the version body from validated form text; blank optional values become null. */
export function toVersionRequest(v: {
  computationType: ComputationType;
  amount: string;
  effectiveFrom: string;
  discountType: DiscountType | '';
  discountValue: string;
  adjustmentAmount: string;
  adjustmentReason: string;
}): ChargeRuleVersionRequest {
  const discount = v.discountType !== '';
  const adjustment = v.adjustmentAmount.trim() !== '';
  const reason = v.adjustmentReason.trim();
  return {
    computationType: v.computationType,
    amount: normalizeDecimal(v.amount) ?? v.amount.trim(),
    effectiveFrom: v.effectiveFrom,
    discountType: discount ? (v.discountType as DiscountType) : null,
    discountValue: discount ? (normalizeDecimal(v.discountValue) ?? v.discountValue.trim()) : null,
    adjustmentAmount: adjustment ? (normalizeDecimal(v.adjustmentAmount) ?? v.adjustmentAmount.trim()) : null,
    adjustmentReason: discount || adjustment ? reason : null,
  };
}

export function useChargeRules(page: number, enabled = true) {
  return useQuery({
    queryKey: billingKeys.ruleList(page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<ChargeRule>>('/charge-rules', { query: { page, size: BILLING_PAGE_SIZE }, signal }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useChargeRule(id: string, enabled = true) {
  return useQuery({
    queryKey: billingKeys.rule(id),
    queryFn: ({ signal }) => apiClient.get<ChargeRule>(`/charge-rules/${encodeURIComponent(id)}`, { signal }),
    enabled,
  });
}

export function useCreateChargeRule() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: CreateChargeRuleRequest) => apiClient.post<ChargeRule>('/charge-rules', input),
    onSuccess: () => qc.invalidateQueries({ queryKey: billingKeys.rules }),
  });
}

export function useUpdateChargeRule(id: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: UpdateChargeRuleRequest) =>
      apiClient.put<ChargeRule>(`/charge-rules/${encodeURIComponent(id)}`, input),
    onSuccess: () => qc.invalidateQueries({ queryKey: billingKeys.rules }),
  });
}

export function useAddChargeRuleVersion(id: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (input: ChargeRuleVersionRequest) =>
      apiClient.post<ChargeRuleVersion>(`/charge-rules/${encodeURIComponent(id)}/versions`, input),
    onSuccess: () => qc.invalidateQueries({ queryKey: billingKeys.rules }),
  });
}

/** Runs invoice generation for a "YYYY-MM" period. A 409 means the period was already billed. */
export function useRunInvoices() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (billingPeriod: string) => apiClient.post<InvoiceRunResult>('/invoice-runs', { billingPeriod }),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: billingKeys.invoices });
      void qc.invalidateQueries({ queryKey: billingKeys.collection });
    },
  });
}

export function useInvoices(period: string, flatId: string, page: number, enabled = true) {
  return useQuery({
    queryKey: billingKeys.invoiceList(period, flatId, page),
    queryFn: ({ signal }) =>
      apiClient.get<Page<InvoiceSummary>>('/invoices', {
        query: { period: period || undefined, flatId: flatId || undefined, page, size: BILLING_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function useInvoice(id: string, enabled = true) {
  return useQuery({
    queryKey: billingKeys.invoice(id),
    queryFn: ({ signal }) => apiClient.get<Invoice>(`/invoices/${encodeURIComponent(id)}`, { signal }),
    enabled,
  });
}

export function useCollectionStatus(period: string, q: string, page: number, enabled = true) {
  return useQuery({
    queryKey: [...billingKeys.collection, period, q, page],
    queryFn: ({ signal }) =>
      apiClient.get<CollectionStatus>('/collection-status', {
        query: { period: period || undefined, q: q || undefined, page, size: BILLING_PAGE_SIZE },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'] as const;

/** "2024-05" -> "May 2024"; anything else is returned unchanged. */
export function periodLabel(period: string | null | undefined): string {
  if (!period) return 'All periods';
  const m = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(period);
  return m ? `${MONTHS[Number(m[2]) - 1]} ${m[1]}` : period;
}

/** "2024-05-01" -> "01 May 2024" without any time-zone shift (a LocalDate has no zone). */
export function dateLabel(date: string | null | undefined): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date ?? '');
  return m ? `${m[3]} ${MONTHS[Number(m[2]) - 1] ?? m[2]} ${m[1]}` : '\u2014';
}

/** Current month as "YYYY-MM" in IST, the society's business time zone (Req 23.2). */
export function currentPeriodIst(now: Date = new Date()): string {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit' }).format(now);
  return parts.slice(0, 7);
}
