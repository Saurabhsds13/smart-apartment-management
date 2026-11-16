package com.societix.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.billing.api.InvoiceLineType;
import com.societix.billing.internal.ChargeEngine.FlatInput;
import com.societix.billing.internal.ChargeEngine.FlatInvoice;
import com.societix.billing.internal.ChargeEngine.Line;
import com.societix.billing.internal.ChargeEngine.RuleTerms;
import com.societix.common.api.Money;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Property-based test for the charge engine's monetary structure (task 23.4; design.md Correctness
 * Property 3; Req 8.9, 8.10, 22.3, 22.5).
 *
 * <p><strong>Feature: societix-platform, Property 3: Monetary structure and reconciliation</strong>
 * - for all generated flats (1-40, whole-paisa areas) and charge-rule versions of all five
 * computation types with random whole-paisa amounts, percent/fixed discounts, positive/negative
 * adjustments and effective dates, every computed invoice has scale-2, non-negative lines; its
 * total is scale-2, non-negative and equals exactly the signed sum of its lines (discount and
 * decrease lines subtract); each rule nets to {@code >= 0}; each line is within half a paisa of
 * its exact value; equal-per-unit shares sum exactly to the Society total and differ by at most
 * one paisa; lines only reference billable input versions; and identical inputs give identical
 * output. {@link Money}'s allocation helpers always conserve the total and spread minimally.
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class ChargeEnginePropertyTest {

    private static final BigDecimal PAISA = new BigDecimal("0.01");
    private static final BigDecimal HALF_PAISA = new BigDecimal("0.005");

    /** A generated rule; ids derive from {@code seed} so that shrinking stays deterministic. */
    record RuleSpec(ComputationType type, BigDecimal amount, int offsetMonths, int day, Disc discount,
                    BigDecimal adjustment, String name, long seed) {
    }

    /** A generated discount. */
    record Disc(DiscountType type, BigDecimal value) {
    }

    /**
     * <strong>Validates: Requirements 8.9, 8.10, 22.3, 22.5</strong>
     */
    @Property(tries = 300)
    void invoicesReconcileExactlyAtPaisaPrecision(@ForAll("periods") YearMonth period,
                                                  @ForAll("flatAreas") List<BigDecimal> areas,
                                                  @ForAll("rules") List<RuleSpec> specs,
                                                  @ForAll long flatSeed) {
        List<FlatInput> flats = new ArrayList<>();
        for (int i = 0; i < areas.size(); i++) {
            flats.add(new FlatInput(new UUID(flatSeed, i), "F-" + i, areas.get(i)));
        }
        List<RuleTerms> rules = new ArrayList<>();
        for (int i = 0; i < specs.size(); i++) {
            rules.add(toTerms(specs.get(i), i, period));
        }

        List<FlatInvoice> invoices = ChargeEngine.compute(period, flats, rules);

        // Determinism: identical inputs give identical output (Req 8.5, 22.4).
        assertThat(ChargeEngine.compute(period, List.copyOf(flats), List.copyOf(rules))).isEqualTo(invoices);

        Map<UUID, RuleTerms> billable = rules.stream().filter(r -> ChargeEngine.isBillable(r, period))
                .collect(Collectors.toMap(RuleTerms::versionId, r -> r));
        assertThat(invoices).hasSize(billable.isEmpty() ? 0 : flats.size());

        Map<UUID, BigDecimal> areaById = flats.stream()
                .collect(Collectors.toMap(FlatInput::id, FlatInput::areaSqFt));
        Map<UUID, List<BigDecimal>> equalShares = new HashMap<>();

        for (FlatInvoice inv : invoices) {
            BigDecimal signedSum = BigDecimal.ZERO;
            Map<UUID, BigDecimal> netPerRule = new HashMap<>();
            for (int i = 0; i < inv.lines().size(); i++) {
                Line line = inv.lines().get(i);
                assertThat(line.lineNo()).isEqualTo(i + 1);
                // Every line is a whole-paisa, non-negative magnitude (Req 8.9, 8.10, 22.3).
                assertThat(line.amount().scale()).isEqualTo(Money.SCALE);
                assertThat(line.amount().signum()).isGreaterThanOrEqualTo(0);
                // Lines only reference billable versions from the input.
                assertThat(billable).containsKey(line.ruleVersionId());

                BigDecimal signed = isDeduction(line.type()) ? line.amount().negate() : line.amount();
                signedSum = signedSum.add(signed);
                netPerRule.merge(line.ruleVersionId(), signed, BigDecimal::add);

                RuleTerms rule = billable.get(line.ruleVersionId());
                if (line.type() == InvoiceLineType.CHARGE) {
                    switch (rule.computationType()) {
                        case AREA_BASED -> {
                            // Rounded once: within half a paisa of the exact rate x area (Req 22.3).
                            BigDecimal exact = rule.amount().multiply(areaById.get(inv.flatId()));
                            assertThat(line.amount().subtract(exact).abs()).isLessThanOrEqualTo(HALF_PAISA);
                        }
                        case EQUAL_PER_UNIT -> equalShares
                                .computeIfAbsent(rule.versionId(), k -> new ArrayList<>()).add(line.amount());
                        default -> assertThat(line.amount()).isEqualTo(rule.amount());
                    }
                }
            }
            // Total: scale 2, >= 0, exactly the signed sum of the lines (Req 8.10, 22.5).
            assertThat(inv.total().scale()).isEqualTo(Money.SCALE);
            assertThat(inv.total().signum()).isGreaterThanOrEqualTo(0);
            assertThat(inv.total().compareTo(signedSum)).isZero();
            // Each rule's charge, discount and adjustment net to >= 0 (Req 8.10).
            netPerRule.values().forEach(net -> assertThat(net.signum()).isGreaterThanOrEqualTo(0));
            // Every billable rule contributes a charge line to every flat.
            Set<UUID> charged = inv.lines().stream().filter(l -> l.type() == InvoiceLineType.CHARGE)
                    .map(Line::ruleVersionId).collect(Collectors.toSet());
            assertThat(charged).isEqualTo(billable.keySet());
        }

        // Equal-per-unit: shares across flats sum exactly to the Society total and differ minimally.
        equalShares.forEach((versionId, shares) -> {
            assertThat(shares).hasSize(flats.size());
            BigDecimal sum = shares.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(sum.compareTo(billable.get(versionId).amount())).isZero();
            BigDecimal max = shares.stream().max(BigDecimal::compareTo).orElseThrow();
            BigDecimal min = shares.stream().min(BigDecimal::compareTo).orElseThrow();
            assertThat(max.subtract(min)).isLessThanOrEqualTo(PAISA);
        });
    }

    /**
     * <strong>Validates: Requirements 22.3, 22.5</strong>
     */
    @Property(tries = 300)
    void allocateEquallyConservesTotalAndSpreadsMinimally(@ForAll("signedPaisa") BigDecimal total,
                                                          @ForAll @IntRange(min = 1, max = 60) int parts) {
        List<BigDecimal> out = Money.allocateEqually(total, parts);

        assertThat(out).hasSize(parts);
        out.forEach(p -> assertThat(p.scale()).isEqualTo(Money.SCALE));
        assertThat(out.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(total)).isZero();
        BigDecimal max = out.stream().max(BigDecimal::compareTo).orElseThrow();
        BigDecimal min = out.stream().min(BigDecimal::compareTo).orElseThrow();
        assertThat(max.subtract(min)).isLessThanOrEqualTo(PAISA);
        assertThat(Money.allocateEqually(total, parts)).isEqualTo(out);
    }

    /**
     * <strong>Validates: Requirements 22.3, 22.5</strong>
     */
    @Property(tries = 300)
    void allocateProportionallyConservesTotalAndStaysWithinAPaisa(@ForAll("paisa") BigDecimal total,
                                                                  @ForAll("weights") List<BigDecimal> weights) {
        List<BigDecimal> out = Money.allocateProportionally(total, weights);

        assertThat(out).hasSize(weights.size());
        assertThat(out.stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(total)).isZero();
        BigDecimal weightSum = weights.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        for (int i = 0; i < out.size(); i++) {
            BigDecimal part = out.get(i);
            assertThat(part.scale()).isEqualTo(Money.SCALE);
            assertThat(part.signum()).isGreaterThanOrEqualTo(0);
            // Each part is floor or floor + 1 paisa of its exact share.
            BigDecimal floor = total.multiply(weights.get(i))
                    .divide(weightSum, Money.SCALE, RoundingMode.FLOOR);
            assertThat(part.subtract(floor)).isBetween(BigDecimal.ZERO, PAISA);
        }
        assertThat(Money.allocateProportionally(total, weights)).isEqualTo(out);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isDeduction(InvoiceLineType type) {
        return switch (type) {
            case CHARGE, ADJUSTMENT_INCREASE -> false;
            case DISCOUNT, ADJUSTMENT_DECREASE -> true;
        };
    }

    private static RuleTerms toTerms(RuleSpec s, int index, YearMonth period) {
        LocalDate from = period.plusMonths(s.offsetMonths()).atDay(s.day());
        Disc d = s.discount();
        boolean adjusted = d != null || s.adjustment() != null;
        return new RuleTerms(new UUID(s.seed(), 2L * index), new UUID(s.seed(), 2L * index + 1), s.name(),
                s.type(), s.amount(), Map.of(), from,
                d == null ? null : d.type(), d == null ? null : d.value(),
                s.adjustment(), adjusted ? "Committee decision" : null);
    }

    // ------------------------------------------------------------------ generators

    @Provide
    Arbitrary<YearMonth> periods() {
        return Combinators.combine(Arbitraries.integers().between(2020, 2035), Arbitraries.integers().between(1, 12))
                .as(YearMonth::of);
    }

    @Provide
    Arbitrary<List<BigDecimal>> flatAreas() {
        Arbitrary<BigDecimal> area = Arbitraries.oneOf(
                Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("10.00")).ofScale(2),
                Arbitraries.bigDecimals().between(new BigDecimal("100.00"), new BigDecimal("99999.99")).ofScale(2));
        return area.list().ofMinSize(1).ofMaxSize(40);
    }

    @Provide
    Arbitrary<List<RuleSpec>> rules() {
        Arbitrary<Disc> disc = Arbitraries.oneOf(
                Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("100.00")).ofScale(2)
                        .map(v -> new Disc(DiscountType.PERCENT, v)),
                amounts().map(v -> new Disc(DiscountType.FIXED, v))).injectNull(0.4);
        Arbitrary<BigDecimal> adjustment = Arbitraries.oneOf(amounts(), amounts().map(BigDecimal::negate))
                .injectNull(0.4);
        Arbitrary<String> name = Arbitraries.of("Maintenance", "Water", "Sinking fund", "Parking").injectNull(0.2);
        Arbitrary<RuleSpec> rule = Combinators.combine(
                Arbitraries.of(ComputationType.class), amounts(), Arbitraries.integers().between(-24, 2),
                Arbitraries.integers().between(1, 28), disc, adjustment, name, Arbitraries.longs())
                .as(RuleSpec::new);
        return rule.list().ofMinSize(0).ofMaxSize(8);
    }

    /** Whole-paisa amounts in 0.01..1e7, biased towards both small and large values. */
    private static Arbitrary<BigDecimal> amounts() {
        return Arbitraries.oneOf(
                Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("10.00")).ofScale(2),
                Arbitraries.bigDecimals().between(new BigDecimal("0.01"), new BigDecimal("10000000.00")).ofScale(2));
    }

    @Provide
    Arbitrary<BigDecimal> paisa() {
        return Arbitraries.oneOf(Arbitraries.just(Money.ZERO), amounts());
    }

    @Provide
    Arbitrary<BigDecimal> signedPaisa() {
        return Arbitraries.oneOf(paisa(), amounts().map(BigDecimal::negate));
    }

    @Provide
    Arbitrary<List<BigDecimal>> weights() {
        return Arbitraries.bigDecimals().between(BigDecimal.ZERO, new BigDecimal("99999.99")).ofScale(2)
                .list().ofMinSize(1).ofMaxSize(40)
                .filter(ws -> ws.stream().anyMatch(w -> w.signum() > 0));
    }
}
