package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.societix.common.api.ConflictException;
import com.societix.common.api.Money;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.societyproperty.api.FlatView;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

/**
 * Property-based test for money conservation across payments, credits, allocations, adjustments and
 * refunds (task 25.4; design.md Correctness Property 6; Req 9.5, 9.6).
 *
 * <p><strong>Feature: societix-platform, Property 6: Money conservation across payments, credits,
 * and allocations (no invoice below zero)</strong> - for all random sequences, over one flat of a
 * Society acting as an Accountant, of financial operations
 * <ul>
 *   <li>{@code recordPayment} with a fresh reference, a random whole-paisa amount and either a random
 *       subset of the flat's invoices as targets or automatic (oldest-first) allocation;</li>
 *   <li>{@code allocateCredit} (targeted subset or automatic);</li>
 *   <li>{@code recordAdjustment} invoice-scoped (a signed waiver/correction) or flat-level (a signed
 *       credit grant/removal);</li>
 *   <li>{@code recordRefund} of a random slice of the unallocated credit;</li>
 * </ul>
 * applied against the fixture's in-memory stores, after EVERY step the following invariants hold
 * exactly at paisa precision:
 * <ol>
 *   <li><strong>No invoice below zero or above its billed total.</strong> Each invoice's derived
 *       outstanding = {@code total - receipt_allocations - credit_allocations - signed invoice
 *       adjustments} lies in {@code [0, total]} (Req 9.5, BR4).</li>
 *   <li><strong>Credit is never overdrawn.</strong> The flat's unallocated credit balance is
 *       {@code >= 0} (Req 9.5, 9.6).</li>
 *   <li><strong>Cash is neither created nor destroyed.</strong> Every rupee received, plus every
 *       rupee of non-cash credit injected by a flat-level adjustment (a signed grant/removal), is
 *       accounted for as either allocated to an invoice (via a receipt or a credit allocation), still
 *       held as unallocated credit, or returned by a refund:
 *       <pre>
 *       sum(receipt amounts) + sum(flat-level adjustment signed amounts)
 *           == sum(receipt_allocations) + sum(credit_allocations) + credit_balance + sum(refunds)
 *       </pre>
 *       where a refund contributes its positive magnitude (the ledger stores it negative). Invoice-
 *       scoped adjustments are non-cash: they waive/correct a derived outstanding without moving any
 *       money, so they are excluded from this cash identity and instead guarded by invariant&nbsp;1.</li>
 * </ol>
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class MoneyConservationPropertyTest {

    private static final YearMonth FIRST = YearMonth.of(2025, 1);

    enum Kind { PAY, ALLOCATE, ADJUST_INVOICE, ADJUST_FLAT, REFUND }

    /**
     * One generated operation.
     *
     * @param kind      which operation
     * @param paise     a magnitude in paise (its meaning depends on {@code kind})
     * @param negative  ADJUST_*: make the signed adjustment amount negative (a correction/removal)
     * @param targeted  PAY/ALLOCATE: target a specific subset of invoices instead of auto; ADJUST_*
     *                  pick an invoice (vs flat-level)
     * @param pickBits  a bitmask selecting which of the flat's invoices to target / which to pick
     */
    record Op(Kind kind, long paise, boolean negative, boolean targeted, long pickBits) {
    }

    /**
     * <strong>Validates: Requirements 9.5, 9.6</strong>
     */
    @Property(tries = 300)
    void moneyIsConservedAndNoBalanceGoesOutOfBounds(@ForAll("invoicePaise") List<Long> invoicePaise,
                                                     @ForAll("ops") List<Op> ops) {
        PaymentFixture fx = new PaymentFixture(MembershipRole.ACCOUNTANT);
        FlatView flat = fx.flat(SOCIETY_A, "A-101");
        List<PaymentFixture.Inv> invoices = new ArrayList<>();
        for (int i = 0; i < invoicePaise.size(); i++) {
            invoices.add(fx.invoice(flat, FIRST.plusMonths(i), paisa(invoicePaise.get(i))));
        }

        int step = 0;
        for (Op op : ops) {
            String ref = "REF-" + step++;
            switch (op.kind()) {
                case PAY -> {
                    BigDecimal amount = BigDecimal.valueOf(op.paise(), 2);
                    List<UUID> targets = op.targeted() ? pick(invoices, op.pickBits()) : null;
                    attempt(() -> fx.service.recordPayment(new RecordPaymentInput(flat.id(),
                            ref, amount, TODAY, PaymentMethod.CASH, targets, null)));
                }
                case ALLOCATE -> {
                    List<UUID> targets = op.targeted() ? pick(invoices, op.pickBits()) : null;
                    attempt(() -> fx.service.allocateCredit(new AllocateCreditInput(flat.id(), targets)));
                }
                case ADJUST_INVOICE -> {
                    if (!invoices.isEmpty()) {
                        UUID inv = invoices.get((int) Math.floorMod(op.pickBits(), invoices.size())).id;
                        BigDecimal amount = signed(op);
                        attempt(() -> fx.service.recordAdjustment(
                                new AdjustmentInput(flat.id(), inv, amount, "property adjust")));
                    }
                }
                case ADJUST_FLAT -> {
                    BigDecimal amount = signed(op);
                    attempt(() -> fx.service.recordAdjustment(
                            new AdjustmentInput(flat.id(), null, amount, "property grant")));
                }
                case REFUND -> {
                    BigDecimal amount = BigDecimal.valueOf(op.paise(), 2);
                    attempt(() -> fx.service.recordRefund(new RefundInput(flat.id(), amount, "property refund")));
                }
                default -> throw new IllegalStateException();
            }
            assertInvariants(fx, flat, invoices);
        }
    }

    /**
     * Asserts Property 6's three invariants against the fixture's stored state.
     */
    private static void assertInvariants(PaymentFixture fx, FlatView flat, List<PaymentFixture.Inv> invoices) {
        // 1. Every invoice's derived outstanding is within [0, total]; never driven below zero or
        //    above the billed total (Req 9.5, BR4).
        for (PaymentFixture.Inv inv : invoices) {
            BigDecimal outstanding = inv.total
                    .subtract(fx.allocated(inv))
                    .subtract(fx.creditAllocated(inv))
                    .subtract(invoiceAdjustments(fx, inv))
                    .setScale(Money.SCALE);
            assertThat(outstanding.signum()).as("invoice outstanding >= 0 for %s", inv.id).isGreaterThanOrEqualTo(0);
            assertThat(outstanding).as("invoice outstanding <= total for %s", inv.id)
                    .isLessThanOrEqualTo(inv.total.setScale(Money.SCALE));
        }

        // 2. The flat's unallocated credit is never overdrawn (Req 9.5, 9.6).
        BigDecimal balance = fx.creditBalance(flat.id());
        assertThat(balance.signum()).as("credit balance >= 0").isGreaterThanOrEqualTo(0);

        // 3. Cash conservation: received + non-cash flat-level adjustments == allocated + held + refunded.
        BigDecimal received = fx.receiptStore.values().stream()
                .filter(r -> r.getFlatId().equals(flat.id()))
                .map(Receipt::getAmount).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal flatAdjustments = fx.ledgerOf(flat.id(), LedgerEntryType.ADJUSTMENT).stream()
                .filter(e -> e.getInvoiceId() == null)
                .map(PaymentLedgerEntry::getAmount).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal receiptAllocated = invoices.stream().map(fx::allocated).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal creditAllocated = invoices.stream().map(fx::creditAllocated).reduce(Money.ZERO, BigDecimal::add);
        BigDecimal refunded = fx.ledgerOf(flat.id(), LedgerEntryType.REFUND).stream()
                .map(e -> e.getAmount().negate()).reduce(Money.ZERO, BigDecimal::add);

        BigDecimal sources = received.add(flatAdjustments).setScale(Money.SCALE);
        BigDecimal sinks = receiptAllocated.add(creditAllocated).add(balance).add(refunded).setScale(Money.SCALE);
        assertThat(sources).as("money conservation: sources == sinks").isEqualByComparingTo(sinks);
    }

    /** The signed sum of invoice-scoped adjustments of an invoice (positive waives outstanding). */
    private static BigDecimal invoiceAdjustments(PaymentFixture fx, PaymentFixture.Inv inv) {
        return fx.ledgerOf(inv.flatId, LedgerEntryType.ADJUSTMENT).stream()
                .filter(e -> inv.id.equals(e.getInvoiceId()))
                .map(PaymentLedgerEntry::getAmount).reduce(Money.ZERO, BigDecimal::add);
    }

    /**
     * Runs an operation; the generated sequence may legitimately be rejected (nothing to allocate,
     * a refund exceeding the held credit, an adjustment that would breach a bound). Such a rejection
     * is a no-op by the service contract, so the post-step invariants still hold.
     */
    private static void attempt(Runnable op) {
        try {
            op.run();
        } catch (ConflictException | ValidationException expected) {
            // A rejected operation changes nothing; invariants are re-checked by the caller.
        }
    }

    /** Picks a subset of the flat's invoices from a bitmask; never empty (falls back to the first). */
    private static List<UUID> pick(List<PaymentFixture.Inv> invoices, long bits) {
        if (invoices.isEmpty()) {
            return null;
        }
        List<UUID> picked = new ArrayList<>();
        for (int i = 0; i < invoices.size(); i++) {
            if ((bits & (1L << i)) != 0) {
                picked.add(invoices.get(i).id);
            }
        }
        if (picked.isEmpty()) {
            picked.add(invoices.get(0).id);
        }
        return picked;
    }

    private static BigDecimal signed(Op op) {
        BigDecimal amount = BigDecimal.valueOf(op.paise(), 2);
        return op.negative() ? amount.negate() : amount;
    }

    private static String paisa(long paise) {
        return BigDecimal.valueOf(paise, 2).toPlainString();
    }

    // ------------------------------------------------------------------ generators

    @Provide
    Arbitrary<List<Long>> invoicePaise() {
        return Arbitraries.longs().between(1, 500_000).list().ofMinSize(1).ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<Op>> ops() {
        Arbitrary<Kind> kinds = Arbitraries.frequencyOf(
                Tuple.of(5, Arbitraries.just(Kind.PAY)),
                Tuple.of(3, Arbitraries.just(Kind.ALLOCATE)),
                Tuple.of(2, Arbitraries.just(Kind.ADJUST_INVOICE)),
                Tuple.of(2, Arbitraries.just(Kind.ADJUST_FLAT)),
                Tuple.of(2, Arbitraries.just(Kind.REFUND)));
        Arbitrary<Op> op = Combinators.combine(
                        kinds,
                        Arbitraries.longs().between(1, 1_000_000),
                        Arbitraries.of(true, false),
                        Arbitraries.of(true, false),
                        Arbitraries.longs().between(0, 63))
                .as(Op::new);
        return op.list().ofMinSize(1).ofMaxSize(30);
    }
}
