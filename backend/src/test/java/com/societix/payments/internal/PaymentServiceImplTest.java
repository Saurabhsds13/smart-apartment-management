package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.SOCIETY_B;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.InvoiceStatus;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.PaymentVerification;
import com.societix.payments.api.ReceiptView;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.societyproperty.api.FlatView;

/** Unit tests for manual payment recording and allocation (task 25.1; Req 9.1-9.4, 9.9, BR3, BR4, BR7). */
class PaymentServiceImplTest {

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
    @DisplayName("a partial payment reduces the invoice, marks it partially_paid and states manual verification")
    void partialPayment() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");

        ReceiptView r = fx.service.recordPayment(pay(f, "CHQ-1", "400.00", inv.id));

        assertThat(r.amount()).isEqualTo(m("400.00"));
        assertThat(r.allocatedAmount()).isEqualTo(m("400.00"));
        assertThat(r.unallocatedAmount()).isEqualTo(m("0.00"));
        assertThat(r.allocations()).hasSize(1);
        assertThat(r.allocations().get(0).billingPeriod()).isEqualTo(APRIL);
        assertThat(r.verification()).isEqualTo(PaymentVerification.MANUAL);
        assertThat(r.method()).isEqualTo(PaymentMethod.CASH);
        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        assertThat(fx.allocated(inv)).isEqualTo(m("400.00"));
        assertThat(fx.paymentStore.values()).singleElement()
                .satisfies(p -> assertThat(p.getVerification()).isEqualTo(PaymentVerification.MANUAL));
    }

    @Test
    @DisplayName("paying the exact outstanding settles the invoice; a second payment completes a partial one")
    void exactAndCompletion() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");

        fx.service.recordPayment(pay(f, "R1", "999.99", inv.id));
        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        ReceiptView second = fx.service.recordPayment(pay(f, "R2", "0.01", inv.id));

        assertThat(second.allocatedAmount()).isEqualTo(m("0.01"));
        assertThat(inv.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(fx.allocated(inv)).isEqualTo(m("1000.00"));
    }

    @Test
    @DisplayName("overpayment never drives an invoice below zero; the excess is credited to the flat")
    void overpaymentLeavesExcessUnallocated() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");

        ReceiptView r = fx.service.recordPayment(pay(f, "R1", "1250.50", inv.id));

        assertThat(r.allocatedAmount()).isEqualTo(m("1000.00"));
        assertThat(r.unallocatedAmount()).isEqualTo(m("250.50"));
        // Req 9.5: the excess is credited to the flat (unallocated == credited), never discarded.
        assertThat(r.creditedAmount()).isEqualTo(m("250.50"));
        assertThat(r.allocatedAmount().add(r.creditedAmount())).isEqualTo(r.amount());
        assertThat(inv.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(fx.allocated(inv)).isEqualTo(m("1000.00"));
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("250.50"));

        // A further payment against the now-settled invoice allocates nothing and credits it all.
        ReceiptView again = fx.service.recordPayment(pay(f, "R2", "10.00", inv.id));
        assertThat(again.allocations()).isEmpty();
        assertThat(again.unallocatedAmount()).isEqualTo(m("10.00"));
        assertThat(again.creditedAmount()).isEqualTo(m("10.00"));
        assertThat(fx.allocated(inv)).isEqualTo(m("1000.00"));
        // The credit accumulates on the single per-flat balance.
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("260.50"));
    }

    @Test
    @DisplayName("without targets the payment settles the flat's open invoices oldest period first")
    void autoAllocationOldestFirst() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var may = fx.invoice(f, MAY, "300.00");
        var april = fx.invoice(f, APRIL, "500.00");

        ReceiptView r = fx.service.recordPayment(pay(f, "R1", "600.00"));

        assertThat(r.allocations()).extracting(a -> a.billingPeriod()).containsExactly(APRIL, MAY);
        assertThat(april.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(may.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        assertThat(fx.allocated(april)).isEqualTo(m("500.00"));
        assertThat(fx.allocated(may)).isEqualTo(m("100.00"));
        assertThat(r.unallocatedAmount()).isEqualTo(m("0.00"));
    }

    @Test
    @DisplayName("allocation arithmetic is exact to the paisa and conserves money")
    void exactMoneyConservation() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var a = fx.invoice(f, APRIL, "0.10");
        var b = fx.invoice(f, MAY, "0.20");

        ReceiptView r = fx.service.recordPayment(pay(f, "R1", "0.25"));

        assertThat(fx.allocated(a)).isEqualTo(m("0.10"));
        assertThat(fx.allocated(b)).isEqualTo(m("0.15"));
        assertThat(r.allocatedAmount()).isEqualTo(m("0.25"));
        assertThat(a.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(b.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
    }

    @Test
    @DisplayName("duplicate external reference (case-insensitive, trimmed) is a conflict and changes nothing")
    void duplicateReference() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");
        fx.service.recordPayment(pay(f, "UTR-77", "100.00", inv.id));

        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "  utr-77 ", "200.00", inv.id)))
                .isInstanceOf(ConflictException.class);

        assertThat(fx.receiptStore).hasSize(1);
        assertThat(fx.allocated(inv)).isEqualTo(m("100.00"));
        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
    }

    @Test
    @DisplayName("the unique-index backstop also yields a conflict when the pre-check misses a race")
    void duplicateReferenceBackstop() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "1000.00");
        fx.service.recordPayment(pay(f, "UTR-77", "100.00", inv.id));
        fx.precheckBlind = true;

        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "UTR-77", "200.00", inv.id)))
                .isInstanceOf(ConflictException.class);

        assertThat(fx.receiptStore).hasSize(1);
        assertThat(fx.allocated(inv)).isEqualTo(m("100.00"));
    }

    @Test
    @DisplayName("the same reference may be used in another society")
    void referenceIsPerSociety() {
        FlatView a = fx.flat(SOCIETY_A, "A-101");
        FlatView b = fx.flat(SOCIETY_B, "B-101");
        fx.service.recordPayment(pay(a, "SAME", "10.00"));
        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_B);

        fx.service.recordPayment(pay(b, "SAME", "10.00"));

        assertThat(fx.receiptStore).hasSize(2);
    }

    @Test
    @DisplayName("non-positive, sub-paisa, missing and oversize amounts are rejected without a receipt")
    void invalidAmounts() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        fx.invoice(f, APRIL, "1000.00");
        for (String bad : List.of("0", "0.00", "-5.00", "10.001", "0.005")) {
            assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "R-" + bad, bad)))
                    .as(bad).isInstanceOf(ValidationException.class);
        }
        assertThatThrownBy(() -> fx.service.recordPayment(new RecordPaymentInput(f.id(), "RN", null, TODAY,
                PaymentMethod.CASH, null, null))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "RBIG", "100000000000000000.00")))
                .isInstanceOf(ValidationException.class);

        // Trailing zeros are not a rounding: 10.500 is 10.50.
        assertThat(fx.service.recordPayment(pay(f, "OK", "10.500")).amount()).isEqualTo(m("10.50"));
        assertThat(fx.receiptStore).hasSize(1);
        verify(fx.audit, org.mockito.Mockito.times(1)).record(any(AuditEntry.class));
    }

    @Test
    @DisplayName("blank reference, future date, missing method, unknown flat are validation errors")
    void invalidFields() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "   ", "10.00")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "x".repeat(101), "10.00")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordPayment(new RecordPaymentInput(f.id(), "R", m("1"),
                TODAY.plusDays(1), PaymentMethod.CASH, null, null))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordPayment(new RecordPaymentInput(f.id(), "R", m("1"),
                TODAY, null, null, null))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.recordPayment(new RecordPaymentInput(UUID.randomUUID(), "R", m("1"),
                TODAY, PaymentMethod.CASH, null, null))).isInstanceOf(ValidationException.class);
        assertThat(fx.receiptStore).isEmpty();
    }

    @Test
    @DisplayName("invoices of another flat, another society, unknown or void are rejected; nothing changes")
    void invalidTargets() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        FlatView other = fx.flat(SOCIETY_A, "A-102");
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        var mine = fx.invoice(f, APRIL, "100.00");
        var otherFlat = fx.invoice(other, APRIL, "100.00");
        var foreignInv = fx.invoice(foreign, APRIL, "100.00");
        var voided = fx.invoice(f, MAY, "100.00");
        voided.status = InvoiceStatus.VOID;

        for (UUID bad : List.of(otherFlat.id, foreignInv.id, voided.id, UUID.randomUUID())) {
            assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "R-" + bad, "50.00", mine.id, bad)))
                    .as(bad.toString()).isInstanceOf(ValidationException.class);
        }
        assertThat(fx.receiptStore).isEmpty();
        assertThat(fx.allocationStore).isEmpty();
        assertThat(mine.status).isEqualTo(InvoiceStatus.ISSUED);
        assertThat(foreignInv.status).isEqualTo(InvoiceStatus.ISSUED);

        // Void invoices are also skipped by automatic allocation.
        ReceiptView auto = fx.service.recordPayment(pay(f, "AUTO", "500.00"));
        assertThat(fx.allocated(voided)).isEqualTo(m("0"));
        assertThat(auto.allocatedAmount()).isEqualTo(m("100.00"));
    }

    @Test
    @DisplayName("a flat of another society cannot be paid for")
    void foreignFlatRejected() {
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        assertThatThrownBy(() -> fx.service.recordPayment(pay(foreign, "R", "10.00")))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.receiptStore).isEmpty();
    }

    @Test
    @DisplayName("PAYMENT_RECORDED audit carries actor, society, amount, invoices and manual verification")
    void auditRecord() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        ReceiptView r = fx.service.recordPayment(pay(f, "R1", "40.00", inv.id));

        var captor = org.mockito.ArgumentCaptor.forClass(AuditEntry.class);
        verify(fx.audit).record(captor.capture());
        AuditEntry e = captor.getValue();
        assertThat(e.action()).isEqualTo("PAYMENT_RECORDED");
        assertThat(e.societyId()).isEqualTo(SOCIETY_A);
        assertThat(e.actorUserId()).isEqualTo(fx.actor().userId());
        assertThat(e.targetId()).isEqualTo(r.id().toString());
        assertThat(e.afterSummary()).contains("40.00", inv.id.toString(), "manual");
    }

    @Test
    @DisplayName("only Society_Admin and Accountant may record; others are denied before any data access")
    void permissions() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT,
                MembershipRole.AUDITOR, MembershipRole.SECURITY_GUARD)) {
            fx.actingAs(role);
            assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "R", "10.00")))
                    .as(role.name()).isInstanceOf(AuthorizationException.class);
        }
        fx.actingAs(MembershipRole.SOCIETY_ADMIN);
        fx.service.recordPayment(pay(f, "R", "10.00"));
        assertThat(fx.receiptStore).hasSize(1);
        verify(fx.audit, org.mockito.Mockito.times(1)).record(any(AuditEntry.class));
    }

    @Test
    @DisplayName("reads: society roles see all receipts, a resident only own flats', others are not-found")
    void readsAndTenantIsolation() {
        FlatView mine = fx.flat(SOCIETY_A, "A-101");
        FlatView theirs = fx.flat(SOCIETY_A, "A-102");
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        var inv = fx.invoice(mine, APRIL, "100.00");
        ReceiptView r1 = fx.service.recordPayment(pay(mine, "R1", "30.00", inv.id));
        ReceiptView r2 = fx.service.recordPayment(pay(theirs, "R2", "20.00"));
        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_B);
        ReceiptView foreignReceipt = fx.service.recordPayment(pay(foreign, "RB", "5.00"));

        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_A);
        assertThat(fx.service.listReceipts(null, null, null, 0, 20).content())
                .extracting(s -> s.id()).containsExactlyInAnyOrder(r1.id(), r2.id());
        assertThat(fx.service.listReceipts(mine.id(), null, null, 0, 20).content()).hasSize(1);
        assertThat(fx.service.getReceipt(r1.id()).allocations()).hasSize(1);
        assertThatThrownBy(() -> fx.service.getReceipt(foreignReceipt.id())).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.OWNER, SOCIETY_A);
        fx.residentOf(mine.id());
        assertThat(fx.service.listReceipts(null, null, null, 0, 20).content())
                .extracting(s -> s.id()).containsExactly(r1.id());
        assertThat(fx.service.listReceipts(theirs.id(), null, null, 0, 20).content()).isEmpty();
        assertThat(fx.service.getReceipt(r1.id()).verification()).isEqualTo(PaymentVerification.MANUAL);
        assertThatThrownBy(() -> fx.service.getReceipt(r2.id())).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.SECURITY_GUARD, SOCIETY_A);
        assertThatThrownBy(() -> fx.service.listReceipts(null, null, null, 0, 20))
                .isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("list filters by received date range and rejects an inverted range")
    void dateRange() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        fx.service.recordPayment(new RecordPaymentInput(f.id(), "OLD", m("1"), TODAY.minusDays(30),
                PaymentMethod.CHEQUE, null, null));
        fx.service.recordPayment(new RecordPaymentInput(f.id(), "NEW", m("1"), TODAY, PaymentMethod.UPI, null, null));

        var recent = fx.service.listReceipts(null, TODAY.minusDays(5), null, 0, 20).content();
        assertThat(recent).extracting(s -> s.externalReference()).containsExactly("NEW");
        assertThat(recent.get(0).method()).isEqualTo(PaymentMethod.UPI);
        assertThatThrownBy(() -> fx.service.listReceipts(null, TODAY, TODAY.minusDays(1), 0, 20))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("PaidAmountProvider sums allocations of non-void invoices per flat and period, excluding excess")
    void paidAmountProvider() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        FlatView g = fx.flat(SOCIETY_A, "A-102");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "200.00");
        var gApril = fx.invoice(g, APRIL, "50.00");
        fx.service.recordPayment(pay(f, "R1", "150.00")); // 100 april + 50 may
        fx.service.recordPayment(pay(g, "R2", "80.00"));   // 50 allocated, 30 excess

        Map<UUID, BigDecimal> all = fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of(f.id(), g.id()));
        assertThat(all.get(f.id())).isEqualTo(m("150.00"));
        assertThat(all.get(g.id())).isEqualTo(m("50.00"));

        Map<UUID, BigDecimal> aprilOnly = fx.paidProvider.paidByFlat(SOCIETY_A, APRIL, Set.of(f.id(), g.id()));
        assertThat(aprilOnly.get(f.id())).isEqualTo(m("100.00"));
        assertThat(aprilOnly.get(g.id())).isEqualTo(m("50.00"));

        may.status = InvoiceStatus.VOID;
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of(f.id())).get(f.id())).isEqualTo(m("100.00"));

        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of(UUID.randomUUID()))).isEmpty();
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of())).isEmpty();
        assertThat(april.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(gApril.status).isEqualTo(InvoiceStatus.PAID);
    }

    @Test
    @DisplayName("a rejected payment never reaches the invoice status update")
    void noStatusChangeOnRejection() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "10.00", inv.id));
        assertThatThrownBy(() -> fx.service.recordPayment(pay(f, "R1", "90.00", inv.id)))
                .isInstanceOf(ConflictException.class);
        assertThat(inv.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        verify(fx.audit, org.mockito.Mockito.times(1)).record(any(AuditEntry.class));
        verify(fx.audit, never()).record(org.mockito.ArgumentMatchers.argThat(
                (AuditEntry e) -> e.afterSummary() != null && e.afterSummary().contains("90.00")));
    }
}
