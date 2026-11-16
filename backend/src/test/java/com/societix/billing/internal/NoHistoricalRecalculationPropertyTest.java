package com.societix.billing.internal;

import static com.societix.billing.internal.InvoiceFixture.SOCIETY_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.InvoiceLineView;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceView;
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
 * Property-based test for no silent historical recalculation (task 23.5; design.md Correctness
 * Property 4; Req 8.7, BR12).
 *
 * <p><strong>Feature: societix-platform, Property 4: No silent historical recalculation</strong> -
 * for all interleavings of operations over 2025-01..2025-12 (generate invoices for a period; add a
 * rule version with a random amount and a random effective date that may lie in the past, in the
 * current period, in the future, or before already-billed periods; add, deactivate or reactivate
 * rules; add flats), applied as an Accountant over the fixture's in-memory stores:
 * <ul>
 *   <li>every previously issued invoice's view (total, lines, rule snapshot, rule version ids) and
 *       its stored raw JSON are unchanged after every step, compared with the snapshot taken at
 *       issue time;</li>
 *   <li>regenerating an already-billed period is rejected with a conflict (409) and changes
 *       nothing;</li>
 *   <li>each newly generated period uses exactly the versions in effect on its first day: per
 *       active rule, the version with the latest {@code effectiveFrom <= first day}.</li>
 * </ul>
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class NoHistoricalRecalculationPropertyTest {

    enum Kind { GENERATE, ADD_VERSION, ADD_RULE, TOGGLE_RULE, ADD_FLAT }

    /**
     * One generated operation.
     *
     * @param kind        what to do
     * @param month       target month index 0..11 for GENERATE; effective month offset for ADD_VERSION
     *                    (index -1..12, i.e. 2024-12..2026-01)
     * @param day         effective day of month for ADD_VERSION (1 = takes effect that period)
     * @param pick        selects a rule (modulo the rule count)
     * @param amountPaise version amount in paise
     * @param equalSplit  ADD_VERSION computation: EQUAL_PER_UNIT when true, else FIXED_PER_UNIT
     */
    record Op(Kind kind, int month, int day, int pick, long amountPaise, boolean equalSplit) {
    }

    /** Everything about an issued invoice that must never change. */
    record Issued(InvoiceView view, BigDecimal storedTotal, String storedSnapshot, List<String> storedLines) {
    }

    private static final YearMonth FIRST = YearMonth.of(2025, 1);

    /**
     * <strong>Validates: Requirements 8.7</strong>
     */
    @Property(tries = 200)
    void issuedInvoicesAreNeverRecalculated(@ForAll("ops") List<Op> ops) {
        InvoiceFixture fx = new InvoiceFixture(MembershipRole.ACCOUNTANT);
        fx.flat(SOCIETY_A, "A-101", null);
        fx.flat(SOCIETY_A, "A-102", null);
        List<ChargeRule> rules = new ArrayList<>();
        ChargeRule first = fx.rule(SOCIETY_A, "Rule-0");
        rules.add(first);
        fx.version(first, ComputationType.FIXED_PER_UNIT, "1000.00", LocalDate.of(2025, 1, 1));

        Map<UUID, Issued> issued = new LinkedHashMap<>();
        Set<YearMonth> billed = new HashSet<>();

        for (Op op : ops) {
            switch (op.kind()) {
                case GENERATE -> generate(fx, FIRST.plusMonths(op.month()), op, issued, billed);
                case ADD_VERSION -> {
                    ChargeRule rule = rules.get(op.pick() % rules.size());
                    LocalDate from = FIRST.plusMonths(op.month()).atDay(op.day());
                    boolean taken = fx.versionStore.values().stream().anyMatch(v ->
                            v.getChargeRuleId().equals(rule.getId()) && v.getEffectiveFrom().equals(from));
                    if (!taken) { // (rule, effective_from) is unique in storage
                        fx.version(rule, op.equalSplit() ? ComputationType.EQUAL_PER_UNIT
                                : ComputationType.FIXED_PER_UNIT,
                                BigDecimal.valueOf(op.amountPaise(), 2).toPlainString(), from);
                    }
                }
                case ADD_RULE -> rules.add(fx.rule(SOCIETY_A, "Rule-" + rules.size()));
                case TOGGLE_RULE -> {
                    ChargeRule rule = rules.get(op.pick() % rules.size());
                    rule.update(rule.getName(), !rule.isActive());
                }
                case ADD_FLAT -> fx.flat(SOCIETY_A, "A-" + (101 + fx.flats.size()), null);
                default -> throw new IllegalStateException();
            }

            // After every step, every issued invoice is exactly as it was at issue time.
            assertThat(fx.invoiceStore.keySet()).as("no invoice removed after %s", op).containsAll(issued.keySet());
            issued.forEach((id, atIssue) -> assertThat(capture(fx, id))
                    .as("invoice %s unchanged after %s", id, op).isEqualTo(atIssue));
        }
    }

    private static void generate(InvoiceFixture fx, YearMonth period, Op op, Map<UUID, Issued> issued,
                                 Set<YearMonth> billed) {
        Map<UUID, Invoice> invoicesBefore = new LinkedHashMap<>(fx.invoiceStore);
        Map<UUID, InvoiceLine> linesBefore = new LinkedHashMap<>(fx.lineStore);

        if (billed.contains(period)) {
            assertThatThrownBy(() -> fx.service.generateForPeriod(period))
                    .as("rerun of billed %s", period)
                    .isInstanceOf(ConflictException.class)
                    .hasMessage(InvoiceServiceImpl.ALREADY_EXISTS);
            assertThat(fx.invoiceStore).as("rejected rerun writes no invoice").isEqualTo(invoicesBefore);
            assertThat(fx.lineStore).as("rejected rerun writes no line").isEqualTo(linesBefore);
            return;
        }

        Map<UUID, ChargeRuleVersion> expected = expectedVersions(fx, period.atDay(1));
        int flatCount = fx.flats.size();
        InvoiceRunResult result = fx.service.generateForPeriod(period);

        if (expected.isEmpty() || flatCount == 0) {
            assertThat(result.outcome()).as("nothing in effect for %s", period)
                    .isEqualTo(InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS);
            assertThat(fx.invoiceStore).isEqualTo(invoicesBefore);
            assertThat(fx.lineStore).isEqualTo(linesBefore);
            return;
        }

        assertThat(result.outcome()).as("run %s after %s", period, op).isEqualTo(InvoiceRunResult.Outcome.GENERATED);
        assertThat(result.invoiceCount()).isEqualTo(flatCount);
        List<Invoice> created = fx.invoiceStore.values().stream()
                .filter(inv -> !invoicesBefore.containsKey(inv.getId())).toList();
        assertThat(created).hasSize(flatCount)
                .allSatisfy(inv -> assertThat(inv.getBillingPeriod()).isEqualTo(period));

        Set<UUID> expectedIds = expected.values().stream().map(ChargeRuleVersion::getId).collect(Collectors.toSet());
        for (Invoice inv : created) {
            InvoiceView view = fx.service.getInvoice(inv.getId());
            Set<UUID> used = view.lines().stream().map(InvoiceLineView::ruleVersionId).collect(Collectors.toSet());
            assertThat(used).as("versions used for %s", period).isEqualTo(expectedIds);
            String snapshot = inv.getRuleSnapshot();
            expectedIds.forEach(v -> assertThat(snapshot).as("snapshot of %s", period).contains(v.toString()));
            issued.put(inv.getId(), capture(fx, inv.getId()));
        }
        billed.add(period);
    }

    /** Model: per ACTIVE rule, the version with the latest effectiveFrom on or before {@code asOf}. */
    private static Map<UUID, ChargeRuleVersion> expectedVersions(InvoiceFixture fx, LocalDate asOf) {
        Map<UUID, ChargeRuleVersion> out = new LinkedHashMap<>();
        for (ChargeRule rule : fx.ruleStore.values()) {
            if (!rule.isActive() || !rule.getSocietyId().equals(SOCIETY_A)) {
                continue;
            }
            fx.versionStore.values().stream()
                    .filter(v -> v.getChargeRuleId().equals(rule.getId()) && !v.getEffectiveFrom().isAfter(asOf))
                    .reduce((a, b) -> b.getEffectiveFrom().isAfter(a.getEffectiveFrom()) ? b : a)
                    .ifPresent(v -> out.put(rule.getId(), v));
        }
        return out;
    }

    private static Issued capture(InvoiceFixture fx, UUID invoiceId) {
        Invoice inv = fx.invoiceStore.get(invoiceId);
        List<String> rawLines = fx.lineStore.values().stream()
                .filter(l -> l.getInvoiceId().equals(invoiceId))
                .sorted(java.util.Comparator.comparingInt(InvoiceLine::getLineNo))
                .map(l -> l.getId() + "|" + l.getLineNo() + "|" + l.getLineType() + "|" + l.getDescription() + "|"
                        + l.getAmount().toPlainString() + "|" + l.getRuleVersionId() + "|" + l.getCalcInput())
                .toList();
        return new Issued(fx.service.getInvoice(invoiceId), inv.getTotal(), inv.getRuleSnapshot(), rawLines);
    }

    @Provide
    Arbitrary<List<Op>> ops() {
        Arbitrary<Kind> kinds = Arbitraries.frequencyOf(
                Tuple.of(5, Arbitraries.just(Kind.GENERATE)),
                Tuple.of(4, Arbitraries.just(Kind.ADD_VERSION)),
                Tuple.of(1, Arbitraries.just(Kind.ADD_RULE)),
                Tuple.of(1, Arbitraries.just(Kind.TOGGLE_RULE)),
                Tuple.of(1, Arbitraries.just(Kind.ADD_FLAT)));
        return Combinators.combine(
                        kinds,
                        Arbitraries.integers().between(-1, 12),
                        Arbitraries.of(1, 1, 2, 15, 28),
                        Arbitraries.integers().between(0, 9),
                        Arbitraries.longs().between(1, 500_000),
                        Arbitraries.of(true, false))
                .as((k, m, d, p, a, e) -> new Op(k, k == Kind.GENERATE ? Math.floorMod(m, 12) : m, d, p, a, e))
                .list().ofMinSize(1).ofMaxSize(30);
    }
}
