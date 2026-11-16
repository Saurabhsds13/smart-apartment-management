package com.societix.billing.api;

import java.time.YearMonth;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Invoice generation and invoice reads for the signed-in user's Society (task 23.2; Req 8.5, 8.6,
 * 8.9, 8.10, 22.5). This is the invoice part of the design's {@code BillingService.generateInvoices}.
 *
 * <h2>Billing period and rule selection</h2>
 * A billing period is a calendar month. A run bills the Society's flats with the version of every
 * ACTIVE charge rule in effect on the <em>first day</em> of the period (latest
 * {@code effectiveFrom <= period start}). A version therefore applies only to periods that start on
 * or after its effective date (Req 8.7, BR12); a one-time version is charged in the first period
 * whose start is on or after its effective date, and never again.
 *
 * <h2>Authorization</h2>
 * Generation requires {@code INVOICE_GENERATE} (Society_Admin, Accountant). Reads require
 * {@code DUES_VIEW}: society-scope roles see every invoice of the Society; flat-scope residents
 * (Owner, Tenant_Resident) see only invoices of flats they are actively associated with; other
 * flats' invoices are not-found (Req 1.7).
 */
public interface InvoiceService {

    /**
     * Generates one invoice per applicable flat for {@code period}, persisting invoices, lines,
     * snapshots and the audit records in one transaction (Req 8.5, 8.6, 16.1).
     *
     * @throws com.societix.common.api.ValidationException if the period is missing, or an
     *         area-based rule applies and a flat has no recorded area (nothing is created)
     * @throws com.societix.common.api.ConflictException if invoices already exist for the period
     *         (nothing is created, existing invoices are unchanged; Req 8.11)
     */
    InvoiceRunResult generateForPeriod(YearMonth period);

    /** Invoices visible to the actor, newest period first; both filters are optional. */
    PageResponse<InvoiceSummaryView> listInvoices(YearMonth period, UUID flatId, int page, int size);

    /** One invoice with its lines and rule snapshot. */
    InvoiceView getInvoice(UUID invoiceId);
}
