package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditEntry;
import com.societix.common.api.ConflictException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.societyproperty.api.FlatView;

/**
 * Financial-correctness and concurrency tests that close the gaps the example suites do not cover
 * (task 25.6; Req 9.2, 9.7, 9.9, 9.10).
 *
 * <p>Duplicate-reference rejection (9.9), payment-amount validation (9.2), and the one-ledger-row and
 * one-audit-record-per-event guarantees (9.7, 9.10) for individual events already have focused
 * example coverage in {@code PaymentServiceImplTest}, {@code PaymentLedgerTest},
 * {@code AdjustmentRefundTest} and the two property tests. This class adds only what those do not:
 * <ol>
 *   <li>an explicit duplicate-<em>processing</em> guard under a simulated concurrent race — a second
 *       {@code recordPayment} of a reference already committed, with the duplicate pre-check blinded
 *       so the unique-index backstop is the sole defence — asserting it leaves exactly one receipt,
 *       every balance, allocation and ledger row of the first payment untouched, and no new audit;</li>
 *   <li>a single consolidated check that a mixed run of all four money-movement events (payment,
 *       credit allocation, adjustment, refund) writes exactly one audit record of the correct action
 *       per event, iterating the event types.</li>
 * </ol>
 */
class PaymentConcurrencyGuardTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final YearMonth MAY = YearMonth.of(2025, 5);

    private final PaymentFixture fx = new PaymentFixture(MembershipRole.ACCOUNTANT);

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    private RecordPaymentInput pay(FlatView flat, String ref, String amount, UUID... invoiceIds) {
        return new RecordPaymentInput(flat.id(), ref, m(amount), TODAY, PaymentMethod.CASH,
                invoiceIds.length == 0 ? null : List.of(invoiceIds), null);
    }

    @Test
    @DisplayName("concurrency: the unique-index backstop stops a racing duplicate and processes it exactly once")
    void duplicateProcessingGuardUnderConcurrency() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");

        // First payment commits: 400 allocated, 600 credited.
        fx.service.recordPayment(pay(f, "UTR-RACE", "1000.00", inv.id)); // fully settles the invoice
        fx.service.recordPayment(pay(f, "EXTRA", "600.00", inv.id));     // nothing outstanding -> 600 credit

        // Snapshot everything the second (racing) call must not disturb.
        int receiptsBefore = fx.receiptStore.size();
        int allocationsBefore = fx.allocationStore.size();
        int ledgerBefore = fx.ledgerStore.size();
        BigDecimal balanceBefore = fx.creditBalance(f.id());
        BigDecimal allocatedBefore = fx.allocated(inv);
        int auditsBefore = auditCount();

        // A concurrent request submitted the same reference; its pre-check already passed before the
        // first committed (so it is blinded here), leaving only ux_receipts_society_reference to stop it.
        fx.precheckBlind = true;
        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "UTR-RACE", "750.00", inv.id)))
                .isInstanceOf(ConflictException.class);

        // Processed exactly once: no second receipt, allocation, credit movement, ledger row or audit.
        assertThat(fx.receiptStore).hasSize(receiptsBefore);
        assertThat(fx.allocationStore).hasSize(allocationsBefore);
        assertThat(fx.ledgerStore).hasSize(ledgerBefore);
        assertThat(fx.creditBalance(f.id())).isEqualTo(balanceBefore);
        assertThat(fx.allocated(inv)).isEqualTo(allocatedBefore);
        assertThat(auditCount()).isEqualTo(auditsBefore);
    }

    @Test
    @DisplayName("concurrency: a racing duplicate even in a DIFFERENT letter case is stopped by the backstop")
    void duplicateProcessingGuardIsCaseInsensitive() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        fx.service.recordPayment(pay(f, "Txn-9", "50.00")); // 50 credit

        int receiptsBefore = fx.receiptStore.size();
        BigDecimal balanceBefore = fx.creditBalance(f.id());
        fx.precheckBlind = true;

        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "  TXN-9 ", "99.00")))
                .isInstanceOf(ConflictException.class);

        assertThat(fx.receiptStore).hasSize(receiptsBefore);
        assertThat(fx.creditBalance(f.id())).isEqualTo(balanceBefore);
    }

    @Test
    @DisplayName("each money movement writes exactly one audit record of its own action (payment, credit, adjust, refund)")
    void everyMoneyMovementWritesExactlyOneAudit() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "200.00");

        // One of every money-movement event, in order.
        fx.service.recordPayment(pay(f, "R1", "500.00", april.id)); // PAYMENT_RECORDED
        fx.service.allocateCredit(new AllocateCreditInput(f.id(), List.of(may.id))); // CREDIT_ALLOCATED
        fx.service.recordAdjustment(new AdjustmentInput(f.id(), null, m("25.00"), "goodwill")); // PAYMENT_ADJUSTED
        fx.service.recordRefund(new RefundInput(f.id(), m("40.00"), "member left")); // PAYMENT_REFUNDED

        var captor = org.mockito.ArgumentCaptor.forClass(AuditEntry.class);
        org.mockito.Mockito.verify(fx.audit, org.mockito.Mockito.times(4)).record(captor.capture());

        // Exactly one audit record per event, each with the right action; iterate the event types.
        var actions = captor.getAllValues().stream()
                .collect(Collectors.groupingBy(AuditEntry::action, Collectors.counting()));
        for (String action : List.of("PAYMENT_RECORDED", "CREDIT_ALLOCATED", "PAYMENT_ADJUSTED", "PAYMENT_REFUNDED")) {
            assertThat(actions).as("exactly one %s audit", action).containsEntry(action, 1L);
        }
        // Every audit is scoped to the acting Society.
        assertThat(captor.getAllValues()).allSatisfy(e -> assertThat(e.societyId()).isEqualTo(SOCIETY_A));
    }

    private int auditCount() {
        return org.mockito.Mockito.mockingDetails(fx.audit).getInvocations().size();
    }
}
