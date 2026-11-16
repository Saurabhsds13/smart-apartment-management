package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.billing.api.InvoiceSettlementService;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PaidAmountProvider;
import com.societix.billing.api.PayableInvoice;
import com.societix.common.api.Money;

/**
 * Payments' implementation of billing's {@link PaidAmountProvider} SPI (tasks 25.1, 25.2; Req 8.12,
 * 9.5, 9.6). "Paid" of a flat is the sum of receipt allocations <em>and</em> credit allocations
 * applied to its NON-void invoices of the period (all periods when {@code null}). Unallocated excess
 * (overpayment) sitting as account credit is NOT paid against an invoice and is excluded. Because
 * neither kind of allocation ever exceeds an invoice's outstanding balance (Req 9.5, 9.6), a flat's
 * paid amount never exceeds its invoiced amount.
 *
 * <p>Receipt allocations carry their paying flat; credit allocations do not (a credit has no
 * receipt), so their totals are keyed by invoice and mapped to a flat through billing's
 * {@link InvoiceSettlementService}. One pass asks billing for every allocated invoice's period and
 * status, in chunks, so no entity of billing is touched.
 */
@Component
class PaymentPaidAmountProvider implements PaidAmountProvider {

    private static final int CHUNK = 1000;

    private final ReceiptAllocationRepository allocations;
    private final CreditAllocationRepository creditAllocations;
    private final PaymentLedgerEntryRepository ledger;
    private final InvoiceSettlementService settlement;

    PaymentPaidAmountProvider(ReceiptAllocationRepository allocations,
            CreditAllocationRepository creditAllocations, PaymentLedgerEntryRepository ledger,
            InvoiceSettlementService settlement) {
        this.allocations = allocations;
        this.creditAllocations = creditAllocations;
        this.ledger = ledger;
        this.settlement = settlement;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> paidByFlat(UUID societyId, YearMonth period, Set<UUID> flatIds) {
        if (flatIds == null || flatIds.isEmpty()) {
            return Map.of();
        }
        List<InvoiceAllocatedTotal> receiptTotals = allocations.sumByFlat(societyId, flatIds);
        List<InvoiceCreditTotal> creditTotals = creditAllocations.sumAllByInvoice(societyId);
        // Req 9.8: a signed invoice adjustment reduces (positive) or increases (negative) the
        // outstanding without touching the invoice's billed total, so it counts toward "paid".
        List<InvoiceCreditTotal> adjustmentTotals = ledger.sumAllAdjustmentsByInvoice(societyId);

        // Resolve every allocated/adjusted invoice to its flat, period and status via billing's API.
        Set<UUID> invoiceIds = new LinkedHashSet<>();
        receiptTotals.forEach(t -> invoiceIds.add(t.invoiceId()));
        creditTotals.forEach(t -> invoiceIds.add(t.invoiceId()));
        adjustmentTotals.forEach(t -> invoiceIds.add(t.invoiceId()));
        Map<UUID, PayableInvoice> invoices = new HashMap<>();
        List<UUID> all = new ArrayList<>(invoiceIds);
        for (int i = 0; i < all.size(); i += CHUNK) {
            settlement.findInvoices(all.subList(i, Math.min(i + CHUNK, all.size())))
                    .forEach(inv -> invoices.put(inv.id(), inv));
        }

        Map<UUID, BigDecimal> paid = new HashMap<>();
        for (InvoiceAllocatedTotal t : receiptTotals) {
            if (counts(invoices.get(t.invoiceId()), period)) {
                paid.merge(t.flatId(), t.total(), BigDecimal::add);
            }
        }
        for (InvoiceCreditTotal t : creditTotals) {
            PayableInvoice inv = invoices.get(t.invoiceId());
            if (counts(inv, period) && flatIds.contains(inv.flatId())) {
                paid.merge(inv.flatId(), t.total(), BigDecimal::add);
            }
        }
        for (InvoiceCreditTotal t : adjustmentTotals) {
            PayableInvoice inv = invoices.get(t.invoiceId());
            if (counts(inv, period) && flatIds.contains(inv.flatId())) {
                paid.merge(inv.flatId(), t.total(), BigDecimal::add);
            }
        }
        paid.replaceAll((flat, sum) -> sum.setScale(Money.SCALE));
        return paid;
    }

    /** An invoice contributes to paid iff it exists, is not void, and matches the period filter. */
    private static boolean counts(PayableInvoice inv, YearMonth period) {
        return inv != null && inv.status() != InvoiceStatus.VOID
                && (period == null || period.equals(inv.billingPeriod()));
    }
}
