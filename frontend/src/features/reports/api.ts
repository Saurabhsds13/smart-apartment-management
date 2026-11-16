import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { apiClient, API_BASE_URL } from '@/lib';
import type { BookingStatus } from '@/features/facilities/api';
import type { MaintenanceStatus } from '@/features/maintenance/api';

/**
 * Tenant-scoped report queries (task 31.4; Req 14.1-14.6). The server derives the society
 * from the session, so no id is sent or keyed (Req 1.2, BR1). Both endpoints require
 * REPORT_GENERATE; the server authorizes every call (Req 17.1).
 */

/** One flat's figures in a financial report. Mirrors the backend FinancialReportRow JSON. */
export interface FinancialReportRow {
  flatId: string;
  flatIdentifier: string;
  buildingName: string;
  /** Decimal strings/numbers; render with formatMoney. */
  invoiced: string | number;
  paid: string | number;
  outstanding: string | number;
  invoiceCount: number;
}

/** Mirrors the backend FinancialReportView JSON. `period` is "YYYY-MM" or null for all periods. */
export interface FinancialReport {
  period: string | null;
  flatCount: number;
  totalInvoiced: string | number;
  totalPaid: string | number;
  totalOutstanding: string | number;
  rows: FinancialReportRow[];
}

/**
 * Mirrors the backend OperationalReportView JSON. Spring serializes the enum-keyed maps with the
 * enum name as the key, so these are partial records keyed by status name.
 */
export interface OperationalReport {
  from: string;
  to: string;
  maintenanceByStatus: Partial<Record<MaintenanceStatus, number>>;
  visitorCount: number;
  bookingsByStatus: Partial<Record<BookingStatus, number>>;
}

// No society or user id in the keys: the server scopes reports to the session's society.
export const reportKeys = {
  all: ['reports'] as const,
  financial: (period: string) => ['reports', 'financial', period] as const,
  operational: (from: string, to: string) => ['reports', 'operational', from, to] as const,
};

/**
 * The financial/collection report for a billing period ("YYYY-MM"), or all periods when `period`
 * is blank. Zeros come back as a well-formed report, never an error (Req 14.5).
 */
export function useFinancialReport(period: string, enabled = true) {
  return useQuery({
    queryKey: reportKeys.financial(period),
    queryFn: ({ signal }) =>
      apiClient.get<FinancialReport>('/reports/financial', {
        query: { period: period || undefined },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled,
  });
}

/**
 * The operational report over an inclusive IST date range (both "YYYY-MM-DD"). Only runs once both
 * dates are present, since the backend requires them. Zeros are a well-formed report (Req 14.5).
 */
export function useOperationalReport(from: string, to: string, enabled = true) {
  return useQuery({
    queryKey: reportKeys.operational(from, to),
    queryFn: ({ signal }) =>
      apiClient.get<OperationalReport>('/reports/operational', {
        query: { from, to },
        signal,
      }),
    placeholderData: keepPreviousData,
    enabled: enabled && Boolean(from) && Boolean(to),
  });
}

/**
 * Builds a same-origin URL to a report's CSV export, carrying the current filters as query params.
 * A plain anchor to this URL downloads with the browser's cookies (same-origin) and the server's
 * Content-Disposition filename. The `.csv` endpoints follow the documented convention
 * ({@code /reports/financial.csv}, {@code /reports/operational.csv}); task 31.2 adds them.
 */
export function financialCsvHref(period: string): string {
  return csvHref('/reports/financial.csv', period ? { period } : {});
}

export function operationalCsvHref(from: string, to: string): string {
  return csvHref('/reports/operational.csv', { from, to });
}

function csvHref(path: string, query: Record<string, string>): string {
  const base = `${API_BASE_URL}${path}`;
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query)) {
    if (value) {
      params.append(key, value);
    }
  }
  const qs = params.toString();
  return qs ? `${base}?${qs}` : base;
}
