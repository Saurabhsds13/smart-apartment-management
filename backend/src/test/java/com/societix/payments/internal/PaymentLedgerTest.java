package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.SOCIETY_B;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.NotFoundException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.LedgerEntryType;
import com.societix.payments.api.LedgerEntryView;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.societyproperty.api.FlatView;

/**
 * Unit tests for the append-only {@code payment_ledger} journal and its chronological read
 * (task 25.3; Req 9.7, 9.8, 9.10). Every financial event writes exactly one ledger row of the
 * right type, sign, related ids and reason; the statement is chronological and scoped like receipts.
 */
class PaymentLedgerTest {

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
    @DisplayName("recording a payment journals a 'payment', a 'receipt_allocation' per invoice, and 'credit_created'")
    void paymentWritesLedgerEntries() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");

        fx.service.recordPayment(pay(f, "R1", "250.00", inv.id)); // 100 allocated, 150 credit

        List<PaymentLedgerEntry> entries = fx.ledgerOf(f.id());
        assertThat(entries).extracting(PaymentLedgerEntry::getEntryType).containsExactly(
                com.societix.payments.internal.LedgerEntryType.PAYMENT,
                com.societix.payments.internal.LedgerEntryType.RECEIPT_ALLOCATION,
                com.societix.payments.internal.LedgerEntryType.CREDIT_CREATED);

        PaymentLedgerEntry payment = fx.ledgerOf(f.id(),
                com.societix.payments.internal.LedgerEntryType.PAYMENT).get(0);
        assertThat(payment.getAmount()).isEqualTo(m("250.00"));
        assertThat(payment.getInvoiceId()).isNull();
        assertThat(payment.getReason()).isNull();

        PaymentLedgerEntry alloc = fx.ledgerOf(f.id(),
                com.societix.payments.internal.LedgerEntryType.RECEIPT_ALLOCATION).get(0);
        assertThat(alloc.getAmount()).isEqualTo(m("100.00"));
        assertThat(alloc.getInvoiceId()).isEqualTo(inv.id);

        PaymentLedgerEntry created = fx.ledgerOf(f.id(),
                com.societix.payments.internal.LedgerEntryType.CREDIT_CREATED).get(0);
        assertThat(created.getAmount()).isEqualTo(m("150.00"));
        assertThat(created.getInvoiceId()).isNull();
    }

    @Test
    @DisplayName("allocating credit journals a 'credit_allocation' per invoice with the invoice id and positive amount")
    void creditAllocationWritesLedgerEntries() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var paid = fx.invoice(f, APRIL, "100.00");
        var open = fx.invoice(f, MAY, "300.00");
        fx.service.recordPayment(pay(f, "R1", "350.00", paid.id)); // 250 credit

        fx.service.allocateCredit(new AllocateCreditInput(f.id(), List.of(open.id)));

        List<PaymentLedgerEntry> creditAllocs = fx.ledgerOf(f.id(),
                com.societix.payments.internal.LedgerEntryType.CREDIT_ALLOCATION);
        assertThat(creditAllocs).hasSize(1);
        assertThat(creditAllocs.get(0).getAmount()).isEqualTo(m("250.00"));
        assertThat(creditAllocs.get(0).getInvoiceId()).isEqualTo(open.id);
    }

    @Test
    @DisplayName("every entry type is written exactly once for its event (payment, allocation, adjustment, refund)")
    void allEntryTypesJournalled() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var april = fx.invoice(f, APRIL, "100.00");
        var may = fx.invoice(f, MAY, "200.00");
        fx.service.recordPayment(pay(f, "R1", "500.00", april.id)); // payment + receipt_alloc + credit_created
        fx.service.allocateCredit(new AllocateCreditInput(f.id(), List.of(may.id))); // credit_allocation
        fx.service.recordAdjustment(new AdjustmentInput(f.id(), null, m("10.00"), "goodwill")); // adjustment
        fx.service.recordRefund(new RefundInput(f.id(), m("50.00"), "member left")); // refund

        assertThat(fx.ledgerOf(f.id())).extracting(PaymentLedgerEntry::getEntryType)
                .containsExactly(
                        com.societix.payments.internal.LedgerEntryType.PAYMENT,
                        com.societix.payments.internal.LedgerEntryType.RECEIPT_ALLOCATION,
                        com.societix.payments.internal.LedgerEntryType.CREDIT_CREATED,
                        com.societix.payments.internal.LedgerEntryType.CREDIT_ALLOCATION,
                        com.societix.payments.internal.LedgerEntryType.ADJUSTMENT,
                        com.societix.payments.internal.LedgerEntryType.REFUND);
    }

    @Test
    @DisplayName("the refund entry is signed negative; all other movements are positive")
    void signConvention() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "300.00", inv.id)); // 200 credit
        fx.service.recordRefund(new RefundInput(f.id(), m("50.00"), "returned"));

        for (PaymentLedgerEntry e : fx.ledgerOf(f.id())) {
            if (e.getEntryType() == com.societix.payments.internal.LedgerEntryType.REFUND) {
                assertThat(e.getAmount()).isEqualTo(m("-50.00"));
            } else {
                assertThat(e.getAmount().signum()).isPositive();
            }
        }
    }

    @Test
    @DisplayName("the ledger read is chronological (oldest first) and scoped to the flat")
    void ledgerReadIsChronologicalAndScoped() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        FlatView other = fx.flat(SOCIETY_A, "A-102");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "250.00", inv.id));
        fx.service.recordPayment(pay(other, "R2", "40.00")); // other flat's credit

        List<LedgerEntryView> statement = fx.service.listLedger(f.id(), null, null);
        assertThat(statement).extracting(LedgerEntryView::entryType).containsExactly(
                LedgerEntryType.PAYMENT, LedgerEntryType.RECEIPT_ALLOCATION, LedgerEntryType.CREDIT_CREATED);
        assertThat(statement).extracting(LedgerEntryView::flatId).containsOnly(f.id());
    }

    @Test
    @DisplayName("a date window filters the statement by when a movement was journalled")
    void ledgerDateWindow() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        var inv = fx.invoice(f, APRIL, "100.00");
        fx.service.recordPayment(pay(f, "R1", "250.00", inv.id)); // journalled at the fixed clock (2025-06-15)

        assertThat(fx.service.listLedger(f.id(), LocalDate.of(2025, 6, 15), LocalDate.of(2025, 6, 15))).isNotEmpty();
        assertThat(fx.service.listLedger(f.id(), LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 31))).isEmpty();
    }

    @Test
    @DisplayName("a resident sees only their own flats' ledger; another flat is not-found")
    void ledgerResidentScope() {
        FlatView mine = fx.flat(SOCIETY_A, "A-101");
        FlatView theirs = fx.flat(SOCIETY_A, "A-102");
        var inv = fx.invoice(mine, APRIL, "100.00");
        fx.service.recordPayment(pay(mine, "R1", "250.00", inv.id));

        fx.actingAs(MembershipRole.OWNER, SOCIETY_A);
        fx.residentOf(mine.id());
        assertThat(fx.service.listLedger(mine.id(), null, null)).isNotEmpty();
        assertThatThrownBy(() -> fx.service.listLedger(theirs.id(), null, null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("reading the ledger requires DUES_VIEW; a security guard is denied")
    void ledgerPermission() {
        FlatView f = fx.flat(SOCIETY_A, "A-101");
        fx.actingAs(MembershipRole.SECURITY_GUARD, SOCIETY_A);
        assertThatThrownBy(() -> fx.service.listLedger(f.id(), null, null))
                .isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("a flat of another society is not-found to the acting society")
    void ledgerTenantIsolation() {
        FlatView foreign = fx.flat(SOCIETY_B, "B-101");
        // Acting as SOCIETY_A; the SOCIETY_B flat resolves to not-found.
        assertThatThrownBy(() -> fx.service.listLedger(foreign.id(), null, null))
                .isInstanceOf(NotFoundException.class);
    }
}
