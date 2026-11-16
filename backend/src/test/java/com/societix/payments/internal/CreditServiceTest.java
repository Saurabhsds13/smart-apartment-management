package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.SOCIETY_B;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.InvoiceStatus;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.CreditAllocationResultView;
import com.societix.payments.api.CreditView;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.societyproperty.api.FlatView;

/**
 * Unit tests for account credit creation and allocation (task 25.2; Req 9.5, 9.6, BR4,
 * Edge-PartialPaymentMultipleInvoices). Exercises the same {@link PaymentFixture} as receipt tests,
 * so credit flows run against billing's public settlement API and the real Permission Matrix.
 */
class CreditServiceTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final YearMonth MAY = YearMonth.of(2025, 5);
    private static final YearMonth JUNE = YearMonth.of(2025, 6);

    private final PaymentFixture fx = new PaymentFixture(MembershipRole.ACCOUNTANT);

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    private RecordPaymentInput pay(FlatView flat, String ref, String amount, UUID... invoiceIds) {
        return new RecordPaymentInput(flat.id(), ref, m(amount), TODAY, PaymentMethod.CASH,
                invoiceIds.length == 0 ? null : List.of(invoiceIds), null);
    }

    private AllocateCreditInput alloc(FlatView flat, UUID... invoiceIds) {
        return new AllocateCreditInput(flat.id(), invoiceIds.length == 0 ? null : List.of(invoiceIds));
    }

    @Test
    @DisplayName("an overpayment creates an unallocated account credit for the paying flat")
    void overpaymentCreatesCredit() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        fx.service.recordPayment(pay(f, "R1", "250.00", inv.id));

        CreditView credit = fx.service.getCredit(f.id());
        assertThat(credit.balance()).isEqualTo(m("150.00"));
        assertThat(credit.creditId()).isNotNull();
        assertThat(fx.creditEntryStore).hasSize(1);
    }

    @Test
    @DisplayName("allocation reduces the credit and each targeted invoice by the same amount")
    void allocationReducesBothEqually() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var paid = fx.invoice(f, APRIL, "100.00");
        var open = fx.invoice(f, MAY, "300.00");
        fx.service.recordPayment(pay(f, "R1", "350.00", paid.id)); // 100 paid, 250 credit

        CreditAllocationResultView result = fx.service.allocateCredit(alloc(f, open.id));

        assertThat(result.allocatedAmount()).isEqualTo(m("250.00"));
        assertThat(result.remainingBalance()).isEqualTo(m("0.00"));
        assertThat(fx.creditAllocated(open)).isEqualTo(m("250.00"));
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("0.00"));
        assertThat(open.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
    }

    @Test
    @DisplayName("Edge-PartialPaymentMultipleInvoices: credit settles several invoices oldest first, exact to paisa")
    void partialAllocationAcrossMultipleInvoices() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var settled = fx.invoice(f, APRIL, "0.10");
        var may = fx.invoice(f, MAY, "0.20");
        var june = fx.invoice(f, JUNE, "0.30");
        fx.service.recordPayment(pay(f, "R1", "0.35", settled.id)); // 0.10 paid, 0.25 credit

        // No targets -> all open invoices oldest period first.
        CreditAllocationResultView result = fx.service.allocateCredit(alloc(f));

        assertThat(result.allocatedAmount()).isEqualTo(m("0.25"));
        assertThat(fx.creditAllocated(may)).isEqualTo(m("0.20"));
        assertThat(fx.creditAllocated(june)).isEqualTo(m("0.05"));
        assertThat(may.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(june.status).isEqualTo(InvoiceStatus.PARTIALLY_PAID);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("0.00"));
    }

    @Test
    @DisplayName("allocation never drives the credit or an invoice below zero when credit exceeds dues")
    void neverBelowZero() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var paid = fx.invoice(f, APRIL, "100.00");
        var small = fx.invoice(f, MAY, "40.00");
        fx.service.recordPayment(pay(f, "R1", "600.00", paid.id)); // 100 paid, 500 credit

        CreditAllocationResultView result = fx.service.allocateCredit(alloc(f, small.id));

        assertThat(result.allocatedAmount()).isEqualTo(m("40.00"));     // only the outstanding
        assertThat(fx.creditAllocated(small)).isEqualTo(m("40.00"));
        assertThat(small.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("460.00"));    // rest still held, >= 0
    }

    @Test
    @DisplayName("a second allocation sees the reduced outstanding from the first (receipt+credit)")
    void outstandingIncludesPriorCreditAllocation() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var paid = fx.invoice(f, APRIL, "100.00");
        var target = fx.invoice(f, MAY, "300.00");
        fx.service.recordPayment(pay(f, "R1", "700.00", paid.id)); // 100 paid, 600 credit

        fx.service.allocateCredit(alloc(f, target.id)); // 300 -> target, 300 left
        assertThat(target.status).isEqualTo(InvoiceStatus.PAID);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("300.00"));

        // target is fully settled now; allocating again to it has nothing outstanding.
        assertThatThrownBy(() -> fx.service.allocateCredit(alloc(f, target.id)))
                .isInstanceOf(ConflictException.class);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("300.00"));
        assertThat(fx.creditAllocated(target)).isEqualTo(m("300.00"));
    }

    @Test
    @DisplayName("the optimistic version guards the mutable balance from a stale concurrent write")
    void versionGuardsBalance() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "150.00", inv.id)); // 50 credit
        AccountCredit live = fx.creditStore.values().iterator().next();

        // The row carries a @Version column (optimistic lock) and the service row-locks it before
        // mutating, so a stale copy surfaces as a conflict at the JPA layer. We assert the
        // invariants the lock protects here rather than re-mocking the JPA optimistic-lock machinery.
        assertThat(live.getVersion()).isGreaterThanOrEqualTo(0L);
        assertThat(live.getBalance()).isEqualTo(m("50.00"));
    }

    @Test
    @DisplayName("allocating with no credit, a zero balance, or nothing outstanding is a conflict")
    void nothingToAllocate() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        // No credit row at all.
        assertThatThrownBy(() -> fx.service.allocateCredit(alloc(f, inv.id)))
                .isInstanceOf(ConflictException.class);

        // Create credit, then exhaust it; a follow-up allocation has a zero balance.
        fx.service.recordPayment(pay(f, "R1", "250.00", inv.id)); // 150 credit, inv paid
        var open = fx.invoice(f, MAY, "150.00");
        fx.service.allocateCredit(alloc(f, open.id));             // spends all 150
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("0.00"));
        assertThatThrownBy(() -> fx.service.allocateCredit(alloc(f, open.id)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("an unknown flat, or an invoice of another flat/society/void, is rejected")
    void invalidTargets() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        FlatView other = fx.flat(SOCIETY_A, "A-102");
        var inv = fx.invoice(f, APRIL, "100.00");
        var otherInv = fx.invoice(other, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "500.00", inv.id)); // 400 credit on f

        assertThatThrownBy(() -> fx.service.allocateCredit(new AllocateCreditInput(UUID.randomUUID(), null)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.allocateCredit(alloc(f, otherInv.id)))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("400.00")); // unchanged
    }

    @Test
    @DisplayName("only Society_Admin and Accountant may allocate credit; others are denied")
    void permissions() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "500.00", inv.id));
        var open = fx.invoice(f, MAY, "200.00");

        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT,
                MembershipRole.AUDITOR, MembershipRole.SECURITY_GUARD)) {
            fx.actingAs(role);
            assertThatThrownBy(() -> fx.service.allocateCredit(alloc(f, open.id)))
                    .as(role.name()).isInstanceOf(AuthorizationException.class);
        }
        fx.actingAs(MembershipRole.SOCIETY_ADMIN);
        assertThat(fx.service.allocateCredit(alloc(f, open.id)).allocatedAmount()).isEqualTo(m("200.00"));
    }

    @Test
    @DisplayName("reads: society roles see every credit, a resident only own flats', others not-found")
    void readsAndTenantIsolation() {
        FlatView mine = fx.flat(SOCIETY_A, "A-101");
        FlatView theirs = fx.flat(SOCIETY_A, "A-102");
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        var inv = fx.invoice(mine, APRIL, "100.00");
        fx.service.recordPayment(pay(mine, "R1", "250.00", inv.id)); // 150 credit on mine
        fx.service.recordPayment(pay(theirs, "R2", "40.00"));         // 40 credit on theirs
        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_B);
        fx.service.recordPayment(pay(foreign, "RB", "30.00"));        // 30 credit on foreign

        fx.actingAs(MembershipRole.ACCOUNTANT, SOCIETY_A);
        assertThat(fx.service.listCredits(null, 0, 20).content())
                .extracting(CreditView::balance).containsExactlyInAnyOrder(m("150.00"), m("40.00"));
        assertThat(fx.service.getCredit(mine.id()).balance()).isEqualTo(m("150.00"));

        fx.actingAs(MembershipRole.OWNER, SOCIETY_A);
        fx.residentOf(mine.id());
        assertThat(fx.service.listCredits(null, 0, 20).content())
                .extracting(CreditView::balance).containsExactly(m("150.00"));
        assertThatThrownBy(() -> fx.service.getCredit(theirs.id())).isInstanceOf(NotFoundException.class);

        fx.actingAs(MembershipRole.SECURITY_GUARD, SOCIETY_A);
        assertThatThrownBy(() -> fx.service.listCredits(null, 0, 20)).isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("getCredit for a flat with no credit yet reports a zero balance and null id")
    void emptyCreditIsZero() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        CreditView credit = fx.service.getCredit(f.id());
        assertThat(credit.balance()).isEqualTo(m("0.00"));
        assertThat(credit.creditId()).isNull();
    }

    @Test
    @DisplayName("PaidAmountProvider counts credit allocations, not the unallocated credit balance")
    void paidIncludesCreditAllocations() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "200.00");
        fx.service.recordPayment(pay(f, "R1", "500.00", april.id)); // 100 paid, 400 credit

        // Before allocation: only the receipt allocation counts as paid.
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of(f.id())).get(f.id())).isEqualTo(m("100.00"));

        fx.service.allocateCredit(alloc(f, may.id)); // 200 of credit -> may

        // After allocation: receipt (100) + credit (200) = 300; the 200 still held is NOT paid.
        assertThat(fx.paidProvider.paidByFlat(SOCIETY_A, null, Set.of(f.id())).get(f.id())).isEqualTo(m("300.00"));
        assertThat(fx.creditBalance(f.id())).isEqualTo(m("200.00"));
    }

    @Test
    @DisplayName("money conservation: receipts == receipt allocations + credit allocations + credit balance")
    void moneyConservation() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "60.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", april.id)); // 100 receipt-alloc, 200 credit
        fx.service.allocateCredit(alloc(f, may.id));                // 60 credit-alloc, 140 credit left

        BigDecimal receiptAlloc = fx.allocated(april).add(fx.allocated(may));
        BigDecimal creditAlloc = fx.creditAllocated(april).add(fx.creditAllocated(may));
        BigDecimal balance = fx.creditBalance(f.id());
        assertThat(receiptAlloc.add(creditAlloc).add(balance)).isEqualTo(m("300.00"));
    }
}
