package com.societix.payments.internal;

import static com.societix.payments.internal.PaymentFixture.SOCIETY_A;
import static com.societix.payments.internal.PaymentFixture.SOCIETY_B;
import static com.societix.payments.internal.PaymentFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.societix.common.api.ConflictException;
import com.societix.identity.api.MembershipRole;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.societyproperty.api.FlatView;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property-based test for duplicate payment-reference rejection (task 25.5; design.md Correctness
 * Property 7; Req 9.9).
 *
 * <p><strong>Feature: societix-platform, Property 7: Duplicate payment-reference rejection</strong> -
 * for all generated sequences of payment attempts over two Societies (A and B), each attempt
 * carrying an external reference drawn from a small pool with deliberate duplicates, case variations
 * ({@code UTR-1} vs {@code utr-1}) and surrounding whitespace, and recorded as an Accountant of the
 * attempt's Society against the fixture's in-memory stores (the receipt store enforces the
 * case-insensitive, trimmed {@code (society, reference)} unique index exactly as the database does),
 * after every attempt:
 * <ul>
 *   <li>the FIRST use of a reference within a Society (compared case-insensitively on the trimmed
 *       text) always succeeds and creates exactly one receipt;</li>
 *   <li>any later attempt whose reference, trimmed and lower-cased, already exists in the SAME
 *       Society is rejected with a 409 {@link ConflictException} and creates no receipt and changes
 *       no stored balance — whether the duplicate is caught by the pre-check or, when the pre-check
 *       is blinded (a simulated race), by the unique-index backstop;</li>
 *   <li>the same reference text is independently acceptable in a DIFFERENT Society;</li>
 *   <li>at all times the number of stored receipts equals the number of distinct
 *       {@code (society, lower(trim(reference)))} first-occurrences.</li>
 * </ul>
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class DuplicateReferencePropertyTest {

    /** A pool of raw references with duplicates, case variants and whitespace padding. */
    private static final List<String> POOL = List.of(
            "UTR-1", "utr-1", "  UTR-1 ", "Utr-1",
            "CHQ/2025/09", "chq/2025/09", " CHQ/2025/09",
            "NEFTxyz", "neftXYZ", "SAME", "same", " same ");

    /**
     * One generated payment attempt.
     *
     * @param societyB record against Society B when true, else Society A
     * @param refIndex which raw reference from {@link #POOL}
     * @param paise    the (always valid) amount in paise
     * @param racing   blind the duplicate pre-check for this attempt (only the unique index stands)
     */
    record Attempt(boolean societyB, int refIndex, long paise, boolean racing) {
        UUID society() {
            return societyB ? SOCIETY_B : SOCIETY_A;
        }

        String rawReference() {
            return POOL.get(Math.floorMod(refIndex, POOL.size()));
        }
    }

    /** The case-insensitive, trimmed identity the unique index and pre-check compare on. */
    private static String key(UUID society, String rawReference) {
        return society + "|" + rawReference.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * <strong>Validates: Requirements 9.9</strong>
     */
    @Property(tries = 300)
    void duplicateReferencesAreRejectedPerSociety(@ForAll("attempts") List<Attempt> attempts) {
        PaymentFixture fx = new PaymentFixture(MembershipRole.ACCOUNTANT);
        FlatView flatA = fx.flat(SOCIETY_A, "A-101");
        FlatView flatB = fx.flat(SOCIETY_B, "B-101");

        Set<String> recordedKeys = new HashSet<>();

        for (Attempt a : attempts) {
            UUID society = a.society();
            FlatView flat = a.societyB() ? flatB : flatA;
            fx.actingAs(MembershipRole.ACCOUNTANT, society);
            fx.precheckBlind = a.racing();

            String refKey = key(society, a.rawReference());
            boolean duplicate = recordedKeys.contains(refKey);

            int receiptsBefore = fx.receiptStore.size();
            Map<UUID, BigDecimal> balancesBefore = creditBalances(fx);
            RecordPaymentInput in = new RecordPaymentInput(flat.id(), a.rawReference(),
                    BigDecimal.valueOf(a.paise(), 2), TODAY, PaymentMethod.CASH, null, null);

            if (duplicate) {
                assertThatThrownBy(() -> fx.service.recordPayment(in))
                        .as("duplicate %s (racing=%s) is a conflict", a.rawReference(), a.racing())
                        .isInstanceOf(ConflictException.class);
                // No second receipt, and no balance moved.
                assertThat(fx.receiptStore.size()).as("duplicate creates no receipt").isEqualTo(receiptsBefore);
                assertThat(creditBalances(fx)).as("duplicate changes no balance").isEqualTo(balancesBefore);
            } else {
                fx.service.recordPayment(in);
                assertThat(fx.receiptStore.size()).as("first use creates one receipt")
                        .isEqualTo(receiptsBefore + 1);
                recordedKeys.add(refKey);
            }

            // The stored receipts always match the distinct (society, normalized-reference) set.
            assertThat(distinctStoredKeys(fx)).as("stored receipts == distinct first-occurrences")
                    .isEqualTo(recordedKeys);
            assertThat(fx.receiptStore).hasSize(recordedKeys.size());
        }
    }

    /** The current credit balance per flat (the only mutable money figure). */
    private static Map<UUID, BigDecimal> creditBalances(PaymentFixture fx) {
        Map<UUID, BigDecimal> out = new LinkedHashMap<>();
        fx.creditStore.values().forEach(c -> out.put(c.getFlatId(), c.getBalance()));
        return out;
    }

    /** The distinct (society, normalized-reference) keys actually present in the receipt store. */
    private static Set<String> distinctStoredKeys(PaymentFixture fx) {
        Set<String> keys = new HashSet<>();
        fx.receiptStore.values().forEach(r ->
                keys.add(key(r.getSocietyId(), r.getExternalReference())));
        return keys;
    }

    // ------------------------------------------------------------------ generators

    @Provide
    Arbitrary<List<Attempt>> attempts() {
        Arbitrary<Attempt> attempt = Combinators.combine(
                        Arbitraries.of(true, false),
                        Arbitraries.integers().between(0, POOL.size() - 1),
                        Arbitraries.longs().between(1, 1_000_000),
                        Arbitraries.of(true, false))
                .as(Attempt::new);
        return attempt.list().ofMinSize(1).ofMaxSize(40);
    }
}
