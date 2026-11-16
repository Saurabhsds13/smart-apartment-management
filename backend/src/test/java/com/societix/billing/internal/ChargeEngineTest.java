package com.societix.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.billing.api.InvoiceLineType;
import com.societix.common.api.Money;
import com.societix.common.api.ValidationException;
import com.societix.billing.internal.ChargeEngine.FlatInput;
import com.societix.billing.internal.ChargeEngine.FlatInvoice;
import com.societix.billing.internal.ChargeEngine.Line;
import com.societix.billing.internal.ChargeEngine.RuleTerms;

/** Focused unit tests for the pure charge engine (task 23.2; Req 8.3, 8.5, 8.6, 8.9, 8.10, 22.3-22.5). */
class ChargeEngineTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final LocalDate JAN_1 = LocalDate.of(2025, 1, 1);

    // Ids sort lexicographically in this order, which is the engine's flat order.
    private static final FlatInput F1 = flat(1, "A-101", "1234.50");
    private static final FlatInput F2 = flat(2, "A-102", "812.25");
    private static final FlatInput F3 = flat(3, "A-103", "1000.15");

    private static FlatInput flat(int n, String identifier, String area) {
        return new FlatInput(UUID.fromString("00000000-0000-7000-8000-00000000000" + n), identifier,
                area == null ? null : new BigDecimal(area));
    }

    private static RuleTerms rule(String name, ComputationType type, String amount, LocalDate from) {
        return terms(name, type, amount, from, null, null, null);
    }

    private static RuleTerms terms(String name, ComputationType type, String amount, LocalDate from,
                                   DiscountType discountType, String discountValue, String adjustment) {
        boolean adjusted = discountType != null || adjustment != null;
        return new RuleTerms(UUID.randomUUID(), UUID.randomUUID(), name, type, new BigDecimal(amount), Map.of(),
                from, discountType, discountValue == null ? null : new BigDecimal(discountValue),
                adjustment == null ? null : new BigDecimal(adjustment), adjusted ? "Committee decision" : null);
    }

    private static List<BigDecimal> amounts(FlatInvoice inv) {
        return inv.lines().stream().map(Line::amount).toList();
    }

    private static void assertReconciles(List<FlatInvoice> invoices) {
        for (FlatInvoice inv : invoices) {
            assertThat(inv.lines()).allSatisfy(l -> {
                assertThat(l.amount().signum()).isGreaterThanOrEqualTo(0);
                assertThat(l.amount().scale()).isEqualTo(2);
            });
            BigDecimal signedSum = inv.lines().stream().map(Line::signedAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
            assertThat(inv.total()).isEqualTo(signedSum.setScale(2));
            assertThat(inv.total().signum()).isGreaterThanOrEqualTo(0);
        }
    }

    @Nested
    @DisplayName("computation types")
    class Types {

        @Test
        @DisplayName("equal-per-unit splits the society total; residual paisa go to the lowest flat id")
        void equalPerUnit() {
            List<FlatInvoice> out = ChargeEngine.compute(APRIL, List.of(F3, F1, F2),
                    List.of(rule("Sinking fund", ComputationType.EQUAL_PER_UNIT, "1000.00", JAN_1)));

            assertThat(out).extracting(FlatInvoice::flatId).containsExactly(F1.id(), F2.id(), F3.id());
            assertThat(out).extracting(FlatInvoice::total)
                    .containsExactly(new BigDecimal("333.34"), new BigDecimal("333.33"), new BigDecimal("333.33"));
            assertThat(Money.sumLines(out.stream().map(FlatInvoice::total).toList()))
                    .isEqualTo(new BigDecimal("1000.00"));
            Map<String, Object> calc = out.get(0).lines().get(0).calcInput();
            assertThat(calc).containsEntry("societyTotal", "1000.00").containsEntry("applicableFlatCount", 3)
                    .containsEntry("lineAmount", "333.34");
            assertThat((String) calc.get("exactShare")).startsWith("333.3333333333");
            assertReconciles(out);
        }

        @Test
        @DisplayName("area-based is rate x area, rounded HALF_UP once per line")
        void areaBased() {
            List<FlatInvoice> out = ChargeEngine.compute(APRIL, List.of(F1, F2, F3),
                    List.of(rule("Maintenance", ComputationType.AREA_BASED, "2.75", JAN_1)));

            // 2.75 x 1234.50 = 3394.875 -> 3394.88; 2.75 x 812.25 = 2233.6875 -> 2233.69;
            // 2.75 x 1000.15 = 2750.4125 -> 2750.41
            assertThat(out).extracting(FlatInvoice::total).containsExactly(
                    new BigDecimal("3394.88"), new BigDecimal("2233.69"), new BigDecimal("2750.41"));
            assertThat(out.get(0).lines().get(0).calcInput())
                    .containsEntry("ratePerSqFt", "2.75")
                    .containsEntry("areaSqFt", "1234.50")
                    .containsEntry("exactAmount", "3394.8750");
            assertReconciles(out);
        }

        @Test
        @DisplayName("area-based HALF_UP boundary: exactly half a paisa rounds up (not to even)")
        void areaBasedHalfUp() {
            FlatInput f = flat(4, "B-1", "100.05");
            List<FlatInvoice> out = ChargeEngine.compute(APRIL, List.of(f),
                    List.of(rule("Maintenance", ComputationType.AREA_BASED, "2.50", JAN_1)));
            // 2.50 x 100.05 = 250.125 -> 250.13 (HALF_EVEN would give 250.12)
            assertThat(out.get(0).total()).isEqualTo(new BigDecimal("250.13"));
        }

        @Test
        @DisplayName("fixed-per-unit charges the amount to every flat")
        void fixedPerUnit() {
            List<FlatInvoice> out = ChargeEngine.compute(APRIL, List.of(F1, F2),
                    List.of(rule("Parking", ComputationType.FIXED_PER_UNIT, "2500.50", JAN_1)));
            assertThat(out).extracting(FlatInvoice::total)
                    .containsExactly(new BigDecimal("2500.50"), new BigDecimal("2500.50"));
            assertThat(out.get(0).lines().get(0).calcInput()).containsEntry("amountPerFlat", "2500.50");
        }

        @Test
        @DisplayName("recurring charges every period from its effective date on, never before")
        void recurring() {
            RuleTerms r = rule("Security", ComputationType.RECURRING, "150.00", LocalDate.of(2025, 4, 1));
            assertThat(ChargeEngine.compute(YearMonth.of(2025, 3), List.of(F1), List.of(r))).isEmpty();
            assertThat(ChargeEngine.compute(APRIL, List.of(F1), List.of(r)).get(0).total())
                    .isEqualTo(new BigDecimal("150.00"));
            assertThat(ChargeEngine.compute(YearMonth.of(2025, 9), List.of(F1), List.of(r)).get(0).total())
                    .isEqualTo(new BigDecimal("150.00"));
        }

        @Test
        @DisplayName("one-time charges only in the first period starting on or after its effective date")
        void oneTime() {
            RuleTerms onFirst = rule("Painting", ComputationType.ONE_TIME, "5000.00", LocalDate.of(2025, 4, 1));
            assertThat(ChargeEngine.compute(APRIL, List.of(F1), List.of(onFirst))).hasSize(1);
            assertThat(ChargeEngine.compute(YearMonth.of(2025, 5), List.of(F1), List.of(onFirst))).isEmpty();

            RuleTerms midMonth = rule("Lift", ComputationType.ONE_TIME, "800.00", LocalDate.of(2025, 4, 15));
            assertThat(ChargeEngine.compute(APRIL, List.of(F1), List.of(midMonth))).isEmpty();
            assertThat(ChargeEngine.compute(YearMonth.of(2025, 5), List.of(F1), List.of(midMonth)).get(0).total())
                    .isEqualTo(new BigDecimal("800.00"));
            assertThat(ChargeEngine.compute(YearMonth.of(2025, 6), List.of(F1), List.of(midMonth))).isEmpty();
        }
    }

    @Nested
    @DisplayName("discounts and adjustments")
    class Adjustments {

        @Test
        @DisplayName("percent discount is an explicit line rounded once and deducted")
        void percentDiscount() {
            RuleTerms r = terms("Maintenance", ComputationType.AREA_BASED, "2.75", JAN_1,
                    DiscountType.PERCENT, "10.00", null);
            FlatInvoice inv = ChargeEngine.compute(APRIL, List.of(F1), List.of(r)).get(0);

            assertThat(inv.lines()).extracting(Line::type)
                    .containsExactly(InvoiceLineType.CHARGE, InvoiceLineType.DISCOUNT);
            // 10% of 3394.88 = 339.488 -> 339.49; total 3394.88 - 339.49
            assertThat(amounts(inv)).containsExactly(new BigDecimal("3394.88"), new BigDecimal("339.49"));
            assertThat(inv.total()).isEqualTo(new BigDecimal("3055.39"));
            assertThat(inv.lines().get(1).calcInput())
                    .containsEntry("discountType", "percent")
                    .containsEntry("discountValue", "10.00")
                    .containsEntry("chargeAmount", "3394.88")
                    .containsEntry("clamped", false)
                    .containsEntry("reason", "Committee decision");
            assertThat(inv.lines().get(1).description()).isEqualTo("Maintenance (discount)");
            assertReconciles(List.of(inv));
        }

        @Test
        @DisplayName("a fixed discount larger than the charge is clamped so nothing goes negative")
        void fixedDiscountClamped() {
            RuleTerms r = terms("Parking", ComputationType.FIXED_PER_UNIT, "300.00", JAN_1,
                    DiscountType.FIXED, "500.00", null);
            FlatInvoice inv = ChargeEngine.compute(APRIL, List.of(F1), List.of(r)).get(0);
            assertThat(amounts(inv)).containsExactly(new BigDecimal("300.00"), new BigDecimal("300.00"));
            assertThat(inv.total()).isEqualTo(new BigDecimal("0.00"));
            assertThat(inv.lines().get(1).calcInput()).containsEntry("clamped", true)
                    .containsEntry("computedDiscount", "500.00");
        }

        @Test
        @DisplayName("positive adjustment adds a line; negative is clamped to what remains after the discount")
        void adjustments() {
            RuleTerms up = terms("Water", ComputationType.FIXED_PER_UNIT, "1000.00", JAN_1, null, null, "125.50");
            FlatInvoice upInv = ChargeEngine.compute(APRIL, List.of(F1), List.of(up)).get(0);
            assertThat(upInv.lines()).extracting(Line::type)
                    .containsExactly(InvoiceLineType.CHARGE, InvoiceLineType.ADJUSTMENT_INCREASE);
            assertThat(upInv.total()).isEqualTo(new BigDecimal("1125.50"));

            RuleTerms down = terms("Water", ComputationType.FIXED_PER_UNIT, "1000.00", JAN_1,
                    DiscountType.PERCENT, "25", "-900.00");
            FlatInvoice downInv = ChargeEngine.compute(APRIL, List.of(F1), List.of(down)).get(0);
            assertThat(downInv.lines()).extracting(Line::type).containsExactly(InvoiceLineType.CHARGE,
                    InvoiceLineType.DISCOUNT, InvoiceLineType.ADJUSTMENT_DECREASE);
            assertThat(amounts(downInv)).containsExactly(
                    new BigDecimal("1000.00"), new BigDecimal("250.00"), new BigDecimal("750.00"));
            assertThat(downInv.total()).isEqualTo(new BigDecimal("0.00"));
            assertThat(downInv.lines().get(2).calcInput()).containsEntry("clamped", true)
                    .containsEntry("adjustmentAmount", "-900.00");
            assertReconciles(List.of(upInv, downInv));
        }
    }

    @Nested
    @DisplayName("reconciliation, applicability and snapshots")
    class Snapshots {

        @Test
        @DisplayName("several rules: lines numbered in rule-name order and total == signed sum of lines")
        void multiRuleReconciles() {
            List<RuleTerms> rules = List.of(
                    rule("Water", ComputationType.FIXED_PER_UNIT, "333.33", JAN_1),
                    terms("Maintenance", ComputationType.AREA_BASED, "2.75", JAN_1, DiscountType.PERCENT, "12.5", null),
                    rule("Corpus", ComputationType.EQUAL_PER_UNIT, "100.00", JAN_1));
            List<FlatInvoice> out = ChargeEngine.compute(APRIL, List.of(F1, F2, F3), rules);

            FlatInvoice first = out.get(0);
            assertThat(first.lines()).extracting(Line::lineNo).containsExactly(1, 2, 3, 4);
            assertThat(first.lines()).extracting(Line::description)
                    .containsExactly("Corpus", "Maintenance", "Maintenance (discount)", "Water");
            // 33.34 + 3394.88 - 424.36 (12.5% of 3394.88 = 424.36) + 333.33
            assertThat(first.total()).isEqualTo(new BigDecimal("3337.19"));
            assertReconciles(out);
        }

        @Test
        @DisplayName("no flats or no billable rule yields no invoices")
        void nothingApplicable() {
            assertThat(ChargeEngine.compute(APRIL, List.of(),
                    List.of(rule("Water", ComputationType.FIXED_PER_UNIT, "10", JAN_1)))).isEmpty();
            assertThat(ChargeEngine.compute(APRIL, List.of(F1), List.of())).isEmpty();
            assertThat(ChargeEngine.compute(APRIL, List.of(F1),
                    List.of(rule("Future", ComputationType.FIXED_PER_UNIT, "10", LocalDate.of(2025, 4, 2))))).isEmpty();
        }

        @Test
        @DisplayName("a flat without an area rejects the run only when an area-based rule applies")
        void missingArea() {
            FlatInput noArea = flat(5, "C-1", null);
            assertThatThrownBy(() -> ChargeEngine.compute(APRIL, List.of(F1, noArea),
                    List.of(rule("Maintenance", ComputationType.AREA_BASED, "2.00", JAN_1))))
                    .isInstanceOfSatisfying(ValidationException.class, e -> assertThat(e.getFieldErrors())
                            .singleElement()
                            .satisfies(err -> assertThat(err.code()).isEqualTo("missing-area")));

            assertThat(ChargeEngine.compute(APRIL, List.of(F1, noArea),
                    List.of(rule("Water", ComputationType.FIXED_PER_UNIT, "10", JAN_1)))).hasSize(2);
        }

        @Test
        @DisplayName("each line records its rule version; the invoice snapshot records versions and inputs")
        void snapshotContents() {
            RuleTerms r = terms("Maintenance", ComputationType.AREA_BASED, "2.75", JAN_1,
                    DiscountType.FIXED, "50.00", null);
            FlatInvoice inv = ChargeEngine.compute(APRIL, List.of(F1, F2), List.of(r)).get(0);

            assertThat(inv.lines()).allSatisfy(l -> {
                assertThat(l.ruleVersionId()).isEqualTo(r.versionId());
                assertThat(l.calcInput()).containsEntry("ruleVersionId", r.versionId().toString())
                        .containsEntry("computationType", "area_based")
                        .containsEntry("effectiveFrom", "2025-01-01")
                        .containsEntry("billingPeriod", "2025-04");
            });

            Map<String, Object> snap = inv.ruleSnapshot();
            assertThat(snap).containsEntry("billingPeriod", "2025-04").containsEntry("asOfDate", "2025-04-01")
                    .containsEntry("currency", "INR").containsEntry("applicableFlatCount", 2)
                    .containsEntry("total", "3344.88")
                    .containsEntry("rounding", ChargeEngine.ROUNDING_POLICY)
                    .containsEntry("intermediatePrecision", ChargeEngine.INTERMEDIATE_PRECISION);
            @SuppressWarnings("unchecked")
            Map<String, Object> flatSnap = (Map<String, Object>) snap.get("flat");
            assertThat(flatSnap).containsEntry("id", F1.id().toString()).containsEntry("areaSqFt", "1234.50");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> ruleSnaps = (List<Map<String, Object>>) snap.get("rules");
            assertThat(ruleSnaps).singleElement().satisfies(o -> assertThat(o)
                    .containsEntry("ruleVersionId", r.versionId().toString())
                    .containsEntry("chargeRuleId", r.chargeRuleId().toString())
                    .containsEntry("ruleName", "Maintenance")
                    .containsEntry("amount", "2.75")
                    .containsEntry("discountType", "fixed")
                    .containsEntry("discountValue", "50.00"));
        }
    }
}
