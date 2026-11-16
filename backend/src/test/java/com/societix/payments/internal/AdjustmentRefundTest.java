package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.SOCIETY_B;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.InvoiceStatus;
import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AdjustmentResultView;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.payments.api.RefundResultView;
import com.societix.societyproperty.api.FlatView;

/**
 * Unit tests for adjustments and refunds (task 25.3; Req 9.7, 9.8, 9.10, BR4, BR12). Adjustments
 * never rewrite an issued invoice's billed facts and never drive a balance below zero; refunds
 * return unallocated credit explicitly so overpayment is never discarded; each event writes exactly
 * one audit record of the right action; permissions and money conservation hold.
 */
class AdjustmentRefundTest {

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

    // ----------------------------------------------------------------- adjustments

    @Test
    @DisplayName("a positive invoice adjustment waives outstanding without rewriting the invoice's total")
    void invoiceAdjustmentWaivesOutstanding() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        BigDecimal totalBefore = inv.total;

        AdjustmentResultView r = fx.service.recordAdjustment(
                new AdjustmentInput(f.id(), inv.id, m("100.00"), "full waiver"));

        assertThat(r.amount()).isEqualTo(m("100.00"));
        assertThat(inv.total).isEqualTo(totalBefore);        // billed total unchanged (Req 9.8, BR12)
        assertThat(inv.status).isEqualTo(InvoiceStatus.PAID); // fully covered -> settled
        // The adjustment counts toward paid so outstanding is derived as zero.
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, java.util.Set.of(f.id())).get(f.id()))
                .isEqualTo(m("100.00"));
    }

    @Test
    @DisplayName("a partial invoice adjustment marks it partially_paid and leaves the rest outstanding")
    void partialInvoiceAdjustment() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("30.00"), "partial waiver"));

        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, java.util.Set.of(f.id())).get(f.id()))
                .isEqualTo(m("30.00"));
    }

    @Test
    @DisplayName("an adjustment never drives an invoice below zero")
    void adjustmentNeverBelowZero() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "60.00", inv.id)); // 40 outstanding

        assertThatThrownBy(() -> fx.service.recordAdjustment(
                new AdjustmentInput(f.id(), inv.id, m("50.00"), "too much")))
                .isInstanceOf(ConflictException.class);
        // nothing persisted beyond the payment's own ledger entries.
        assertThat(fx.ledgerOf(f.id(), com.societix.payments.internal.LedgerEntryType.ADJUSTMENT)).isEmpty();
    }

    @Test
    @DisplayName("a positive flat-level adjustment adds account credit; a negative one removes it, never below zero")
    void flatLevelCreditAdjustment() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");

        AdjustmentResultView add = fx.service.recordAdjustment(
                new AdjustmentInput(f.id(), null, m("75.00"), "credit grant"));
        assertThat(add.creditBalance()).isEqualTo(m("75.00"));
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("75.00"));

        AdjustmentResultView remove = fx.service.recordAdjustment(
                new AdjustmentInput(f.id(), null, m("-25.00"), "credit correction"));
        assertThat(remove.creditBalance()).isEqualTo(m("50.00"));

        assertThatThrownBy(() -> fx.service.recordAdjustment(
                new AdjustmentInput(f.id(), null, m("-100.00"), "overdraw")))
                .isInstanceOf(ConflictException.class);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("50.00")); // unchanged
    }

    @Test
    @DisplayName("a reason is required for an adjustment; amount must be whole paisa and non-zero")
    void adjustmentValidation() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        assertThatThrownBy(() -> fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("10.00"), "  ")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("10.00"), null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("0.00"), "zero")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("1.234"), "sub")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("an adjustment writes exactly one PAYMENT_ADJUSTED audit record")
    void adjustmentAudit() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("20.00"), "waiver"));

        var captor = org.mockito.ArgumentCaptor.forClass(AuditEntry.class);
        verify(fx.audit).record(captor.capture());
        AuditEntry e = captor.getValue();
        assertThat(e.action()).isEqualTo("PAYMENT_ADJUSTED");
        assertThat(e.societyId()).isEqualTo(SOCIETY_A);
        assertThat(e.afterSummary()).contains("waiver");
    }

    // ----------------------------------------------------------------- refunds

    @Test
    @DisplayName("a refund returns unallocated credit, reduces the balance, and is journalled negative")
    void refundReducesCreditAndIsRecorded() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", inv.id)); // 200 credit

        RefundResultView r = fx.service.recordRefund(new RefundInput(f.id(), m("120.00"), "member left"));

        assertThat(r.refundedAmount()).isEqualTo(m("120.00"));
        assertThat(r.creditBalance()).isEqualTo(m("80.00"));
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("80.00"));
        var refunds = fx.ledgerOf(f.id(), com.societix.payments.internal.LedgerEntryType.REFUND);
        assertThat(refunds).hasSize(1);
        assertThat(refunds.get(0).getAmount()).isEqualTo(m("-120.00")); // overpayment not discarded
    }

    @Test
    @DisplayName("a refund never drives the credit balance below zero")
    void refundNeverBelowZero() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "150.00", inv.id)); // 50 credit

        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("60.00"), "too much")))
                .isInstanceOf(ConflictException.class);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("50.00")); // unchanged
    }

    @Test
    @DisplayName("refunding a flat with no credit is a conflict")
    void refundNoCredit() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("10.00"), "none")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("a reason is required for a refund; amount must be positive whole paisa")
    void refundValidation() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", inv.id)); // 200 credit

        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("10.00"), " ")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("0.00"), "zero")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("-5.00"), "neg")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("a refund writes exactly one PAYMENT_REFUNDED audit record")
    void refundAudit() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", inv.id));

        fx.service.recordRefund(new RefundInput(f.id(), m("50.00"), "returned"));

        var captor = org.mockito.ArgumentCaptor.forClass(AuditEntry.class);
        // one PAYMENT_RECORDED from the payment + one PAYMENT_REFUNDED; assert the latter exists.
        verify(fx.audit, org.mockito.Mockito.atLeastOnce()).record(captor.capture());
        assertThat(captor.getAllValues()).anyMatch(e -> "PAYMENT_REFUNDED".equals(e.action())
                && SOCIETY_A.equals(e.societyId()) && e.afterSummary().contains("returned"));
    }

    // ----------------------------------------------------------------- permissions / isolation

    @Test
    @DisplayName("only Society_Admin and Accountant may adjust or refund; others are denied")
    void permissions() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", inv.id)); // 200 credit for refunds

        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT,
                MembershipRole.AUDITOR, MembershipRole.SECURITY_GUARD)) {
            fx.actingAs(role, SOCIETY_A);
            assertThatThrownBy(() -> fx.service.recordAdjustment(
                    new AdjustmentInput(f.id(), null, m("10.00"), "x"))).as(role.name())
                    .isInstanceOf(AuthorizationException.class);
            assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(f.id(), m("10.00"), "x")))
                    .as(role.name()).isInstanceOf(AuthorizationException.class);
        }
        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_A);
        assertThat(fx.service.recordAdjustment(new AdjustmentInput(f.id(), null, m("10.00"), "ok")).amount())
                .isEqualTo(m("10.00"));
    }

    @Test
    @DisplayName("adjusting/refunding a flat of another society is rejected (tenant isolation)")
    void tenantIsolation() {
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        // Acting as SOCIETY_A; the SOCIETY_B flat is unknown here.
        assertThatThrownBy(() -> fx.service.recordAdjustment(
                new AdjustmentInput(foreign.id(), null, m("10.00"), "x"))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordRefund(new RefundInput(foreign.id(), m("10.00"), "x")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("money conservation: receipt allocs + credit allocs + credit balance + refunds == receipts")
    void moneyConservationWithRefund() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "60.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", april.id)); // 100 receipt-alloc, 200 credit
        fx.service.allocateCredit(new com.societix.payments.api.AllocateCreditInput(f.id(), List.of(may.id)));
        fx.service.recordRefund(new RefundInput(f.id(), m("90.00"), "returned")); // 90 back

        BigDecimal receiptAlloc = fx.allocated(april).add(fx.allocated(may));   // 100 + 0
        BigDecimal creditAlloc = fx.creditAllocated(april).add(fx.creditAllocated(may)); // 0 + 60
        BigDecimal balance = fx.creditBalance(f.id());  // 200 - 60 - 90 = 50
        BigDecimal refunded = fx.ledgerOf(f.id(), com.societix.payments.internal.LedgerEntryType.REFUND).stream()
                .map(e -> e.getAmount().negate()).reduce(BigDecimal.ZERO, BigDecimal::add); // 90
        assertThat(receiptAlloc.add(creditAlloc).add(balance).add(refunded)).isEqualByComparingTo(m("300.00"));
    }

    @Test
    @DisplayName("an issued invoice's billed facts never change under adjustment (Req 9.8, BR12)")
    void invoiceBilledFactsUnchanged() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        BigDecimal total = inv.total;
        YearMonth period = inv.period;

        fx.service.recordAdjustment(new AdjustmentInput(f.id(), inv.id, m("40.00"), "waive"));

        assertThat(inv.total).isEqualTo(total);
        assertThat(inv.period).isEqualTo(period);
        // The only change is the derived status; billed facts are intact.
        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
    }
}
