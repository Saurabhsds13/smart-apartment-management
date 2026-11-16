package com.societix.billing.internal;

import static com.societix.billing.internal.InvoiceFixture.SOCIETY_A;
import static com.societix.billing.internal.InvoiceFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockingDetails;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.common.api.ConflictException;
import com.societix.identity.api.MembershipRole;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tuple;

/**
 * Property-based test for invoice-generation idempotency (task 23.6; design.md Correctness
 * Property 5; Req 8.11, BR2, Edge-ConcurrentInvoiceRuns).
 *
 * <p><strong>Feature: societix-platform, Property 5: Invoice generation idempotency</strong> - for
 * all interleavings, over two Societies (A and B) and the periods 2025-01..2025-06, of invoice-run
 * attempts (normal, or "racing": the run-start guard is blinded as if a concurrent run had not yet
 * committed, so only the {@code (society, flat, period)} unique-constraint backstop can stop it),
 * flat additions and charge-rule version additions, applied as an Accountant of the target Society
 * over the fixture's in-memory stores, after every step:
 * <ul>
 *   <li>at most one invoice exists per (Society, Flat, period) - no duplicate ever;</li>
 *   <li>the first successful run of a (Society, period) creates exactly one invoice per flat of that
 *       Society, each with at least one line;</li>
 *   <li>every later attempt for a billed (Society, period), normal or racing, is rejected with a
 *       409 {@link ConflictException} ({@code ALREADY_EXISTS}) and changes neither the invoice store,
 *       the line store, nor the audit trail;</li>
 *   <li>a run in one Society never touches the other Society's invoices or lines, nor is it blocked
 *       by the other Society's billed periods;</li>
 *   <li>a NO_APPLICABLE_FLATS run (no flats, or no rule version in effect) writes nothing and does not
 *       count as billed.</li>
 * </ul>
 *
 * <p>Real-thread concurrency is not exercised here: the fixture's stores, {@code guardBlind} flag
 * and Mockito answers are not thread-safe. Concurrent runs against a real database (advisory lock
 * plus unique constraint) are covered by the Testcontainers test of task 23.7.
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class InvoiceIdempotencyPropertyTest {

    enum Kind { GENERATE, ADD_FLAT, ADD_VERSION }

    /**
     * One generated step.
     *
     * @param kind     what to do
     * @param societyB target Society B when true, else A
     * @param month    GENERATE: period index 0..5 (2025-01..2025-06); ADD_VERSION: effective month
     *                 index -2..7 (2024-11..2025-08), effective on day 1
     * @param racing   GENERATE: blind the run-start guard for this attempt (simulated concurrent run)
     * @param pick     ADD_VERSION: selects an existing rule of the Society (or a new one)
     * @param paise    ADD_VERSION: amount in paise
     * @param equal    ADD_VERSION: EQUAL_PER_UNIT when true, else FIXED_PER_UNIT
     */
    record Step(Kind kind, boolean societyB, int month, boolean racing, int pick, long paise, boolean equal) {
        UUID society() {
            return societyB ? SOCIETY_B : SOCIETY_A;
        }
    }

    /** Random initial setup of one Society. */
    record Setup(int flats, List<Integer> versionMonths) {
    }

    private static final YearMonth FIRST = YearMonth.of(2025, 1);

    /**
     * <strong>Validates: Requirements 8.11</strong>
     */
    @Property(tries = 200)
    void invoiceGenerationIsIdempotent(@ForAll("setup") Setup setupA, @ForAll("setup") Setup setupB,
                                       @ForAll("steps") List<Step> steps) {
        InvoiceFixture fx = new InvoiceFixture(MembershipRole.ACCOUNTANT);
        Map<UUID, List<ChargeRule>> rules = new HashMap<>();
        seed(fx, SOCIETY_A, setupA, rules);
        seed(fx, SOCIETY_B, setupB, rules);
        Set<String> billed = new HashSet<>(); // "society|period"

        for (Step step : steps) {
            switch (step.kind()) {
                case GENERATE -> attempt(fx, step, billed);
                case ADD_FLAT -> fx.flat(step.society(), "F-" + fx.flats.size(), null);
                case ADD_VERSION -> addVersion(fx, step, rules);
                default -> throw new IllegalStateException();
            }
            assertNoDuplicates(fx, step);
            assertBilledMatchesStore(fx, billed, step);
        }
    }

    private static void attempt(InvoiceFixture fx, Step step, Set<String> billed) {
        UUID society = step.society();
        UUID other = step.societyB() ? SOCIETY_A : SOCIETY_B;
        YearMonth period = FIRST.plusMonths(step.month());
        String runKey = society + "|" + period;
        fx.actingAs(MembershipRole.ACCOUNTANT, society);

        Map<UUID, Invoice> invoicesBefore = new LinkedHashMap<>(fx.invoiceStore);
        Map<UUID, InvoiceLine> linesBefore = new LinkedHashMap<>(fx.lineStore);
        Map<UUID, Invoice> otherInvoices = invoicesOf(fx, other);
        Map<UUID, InvoiceLine> otherLines = linesOf(fx, other);
        int auditsBefore = auditCount(fx);
        int locksBefore = fx.lockedRunKeys.size();
        Set<UUID> flatIds = flatsOf(fx, society);
        boolean anyRuleInEffect = anyRuleInEffect(fx, society, period.atDay(1));

        fx.guardBlind = step.racing();
        try {
            if (billed.contains(runKey)) {
                assertThatThrownBy(() -> fx.service.generateForPeriod(period))
                        .as("re-run (%s) of billed %s", step.racing() ? "racing" : "normal", runKey)
                        .isInstanceOf(ConflictException.class)
                        .hasMessage(InvoiceServiceImpl.ALREADY_EXISTS);
                assertThat(fx.invoiceStore).as("rejected re-run writes no invoice: %s", step).isEqualTo(invoicesBefore);
                assertThat(fx.lineStore).as("rejected re-run writes no line: %s", step).isEqualTo(linesBefore);
                assertThat(auditCount(fx)).as("rejected re-run is not audited: %s", step).isEqualTo(auditsBefore);
            } else {
                InvoiceRunResult result = fx.service.generateForPeriod(period);
                Map<UUID, Invoice> created = new LinkedHashMap<>(fx.invoiceStore);
                created.keySet().removeAll(invoicesBefore.keySet());

                if (flatIds.isEmpty() || !anyRuleInEffect) {
                    assertThat(result.outcome()).as("nothing applicable: %s", step)
                            .isEqualTo(InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS);
                    assertThat(result.invoiceCount()).isZero();
                    assertThat(fx.invoiceStore).isEqualTo(invoicesBefore);
                    assertThat(fx.lineStore).isEqualTo(linesBefore);
                } else {
                    assertThat(result.outcome()).as("first run: %s", step)
                            .isEqualTo(InvoiceRunResult.Outcome.GENERATED);
                    assertThat(result.invoiceCount()).isEqualTo(flatIds.size());
                    // Exactly one invoice per flat of this Society, all for this period.
                    assertThat(created.values()).allSatisfy(inv -> {
                        assertThat(inv.getSocietyId()).isEqualTo(society);
                        assertThat(inv.getBillingPeriod()).isEqualTo(period);
                    });
                    assertThat(created.values().stream().map(Invoice::getFlatId).toList())
                            .as("one invoice per flat: %s", step)
                            .containsExactlyInAnyOrderElementsOf(flatIds);
                    // Existing invoices and lines untouched; new lines belong to new invoices only.
                    invoicesBefore.forEach((id, inv) -> assertThat(fx.invoiceStore.get(id)).isSameAs(inv));
                    linesBefore.forEach((id, l) -> assertThat(fx.lineStore.get(id)).isSameAs(l));
                    Map<UUID, Long> linesPerInvoice = fx.lineStore.values().stream()
                            .filter(l -> !linesBefore.containsKey(l.getId()))
                            .collect(Collectors.groupingBy(InvoiceLine::getInvoiceId, Collectors.counting()));
                    assertThat(linesPerInvoice.keySet()).isEqualTo(created.keySet());
                    billed.add(runKey);
                }
                assertThat(auditCount(fx)).as("a completed run is audited: %s", step).isGreaterThan(auditsBefore);
            }
        } finally {
            fx.guardBlind = false;
        }

        // Every attempt (accepted or rejected) serializes on its own (Society, period) lock.
        assertThat(fx.lockedRunKeys.subList(locksBefore, fx.lockedRunKeys.size())).containsExactly(runKey);
        // The other Society is never affected.
        assertThat(invoicesOf(fx, other)).as("other Society's invoices: %s", step).isEqualTo(otherInvoices);
        assertThat(linesOf(fx, other)).as("other Society's lines: %s", step).isEqualTo(otherLines);
    }

    /** At most one invoice per (Society, Flat, period), and every line belongs to an invoice of its Society. */
    private static void assertNoDuplicates(InvoiceFixture fx, Step step) {
        Map<String, Long> perKey = fx.invoiceStore.values().stream().collect(Collectors.groupingBy(
                inv -> inv.getSocietyId() + "|" + inv.getFlatId() + "|" + inv.getBillingPeriod(),
                Collectors.counting()));
        assertThat(perKey.values()).as("no duplicate invoice after %s", step).allMatch(n -> n == 1);
        assertThat(fx.lineStore.values()).allSatisfy(l -> {
            Invoice owner = fx.invoiceStore.get(l.getInvoiceId());
            assertThat(owner).as("line without invoice after %s", step).isNotNull();
            assertThat(owner.getSocietyId()).isEqualTo(l.getSocietyId());
        });
    }

    /** Only GENERATED runs bill a period: NO_APPLICABLE_FLATS and rejected runs never do. */
    private static void assertBilledMatchesStore(InvoiceFixture fx, Set<String> billed, Step step) {
        Set<String> stored = fx.invoiceStore.values().stream()
                .map(inv -> inv.getSocietyId() + "|" + inv.getBillingPeriod())
                .collect(Collectors.toSet());
        assertThat(stored).as("billed (Society, period) pairs after %s", step).isEqualTo(billed);
    }

    private static void seed(InvoiceFixture fx, UUID society, Setup setup, Map<UUID, List<ChargeRule>> rules) {
        List<ChargeRule> own = new java.util.ArrayList<>();
        rules.put(society, own);
        for (int i = 0; i < setup.flats(); i++) {
            fx.flat(society, "S-" + i, null);
        }
        for (int i = 0; i < setup.versionMonths().size(); i++) {
            ChargeRule r = fx.rule(society, "Rule-" + i);
            own.add(r);
            fx.version(r, ComputationType.FIXED_PER_UNIT, "1000.00", FIRST.plusMonths(setup.versionMonths().get(i)).atDay(1));
        }
    }

    private static void addVersion(InvoiceFixture fx, Step step, Map<UUID, List<ChargeRule>> rules) {
        List<ChargeRule> own = rules.get(step.society());
        ChargeRule rule;
        if (own.isEmpty() || step.pick() % (own.size() + 1) == own.size()) {
            rule = fx.rule(step.society(), "Rule-" + own.size());
            own.add(rule);
        } else {
            rule = own.get(step.pick() % (own.size() + 1));
        }
        LocalDate from = FIRST.plusMonths(step.month()).atDay(1);
        boolean taken = fx.versionStore.values().stream().anyMatch(v ->
                v.getChargeRuleId().equals(rule.getId()) && v.getEffectiveFrom().equals(from));
        if (!taken) { // (rule, effective_from) is unique in storage
            fx.version(rule, step.equal() ? ComputationType.EQUAL_PER_UNIT : ComputationType.FIXED_PER_UNIT,
                    BigDecimal.valueOf(step.paise(), 2).toPlainString(), from);
        }
    }

    private static boolean anyRuleInEffect(InvoiceFixture fx, UUID society, LocalDate asOf) {
        return fx.ruleStore.values().stream()
                .filter(r -> r.isActive() && r.getSocietyId().equals(society))
                .anyMatch(r -> fx.versionStore.values().stream().anyMatch(v ->
                        v.getChargeRuleId().equals(r.getId()) && !v.getEffectiveFrom().isAfter(asOf)));
    }

    private static Set<UUID> flatsOf(InvoiceFixture fx, UUID society) {
        return fx.flatSociety.entrySet().stream().filter(e -> e.getValue().equals(society))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    private static Map<UUID, Invoice> invoicesOf(InvoiceFixture fx, UUID society) {
        Map<UUID, Invoice> out = new LinkedHashMap<>();
        fx.invoiceStore.forEach((id, inv) -> {
            if (inv.getSocietyId().equals(society)) {
                out.put(id, inv);
            }
        });
        return out;
    }

    private static Map<UUID, InvoiceLine> linesOf(InvoiceFixture fx, UUID society) {
        Map<UUID, InvoiceLine> out = new LinkedHashMap<>();
        fx.lineStore.forEach((id, l) -> {
            if (l.getSocietyId().equals(society)) {
                out.put(id, l);
            }
        });
        return out;
    }

    private static int auditCount(InvoiceFixture fx) {
        return mockingDetails(fx.audit).getInvocations().size();
    }

    @Provide
    Arbitrary<Setup> setup() {
        return Combinators.combine(
                        Arbitraries.integers().between(0, 4),
                        Arbitraries.integers().between(-2, 7).list().ofMaxSize(2))
                .as(Setup::new);
    }

    @Provide
    Arbitrary<List<Step>> steps() {
        Arbitrary<Kind> kinds = Arbitraries.frequencyOf(
                Tuple.of(8, Arbitraries.just(Kind.GENERATE)),
                Tuple.of(1, Arbitraries.just(Kind.ADD_FLAT)),
                Tuple.of(2, Arbitraries.just(Kind.ADD_VERSION)));
        return Combinators.combine(
                        kinds,
                        Arbitraries.of(true, false),
                        Arbitraries.integers().between(-2, 7),
                        Arbitraries.frequency(Tuple.of(1, true), Tuple.of(1, false)),
                        Arbitraries.integers().between(0, 9),
                        Arbitraries.longs().between(1, 500_000),
                        Arbitraries.of(true, false))
                .as((k, b, m, r, p, a, e) -> new Step(k, b,
                        k == Kind.GENERATE ? Math.floorMod(m, 6) : m, k == Kind.GENERATE && r, p, a, e))
                .list().ofMinSize(1).ofMaxSize(40);
    }
}
