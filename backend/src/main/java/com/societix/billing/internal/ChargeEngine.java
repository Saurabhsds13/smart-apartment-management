package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.billing.api.InvoiceLineType;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.Money;
import com.societix.common.api.ValidationException;

/**
 * The pure, side-effect-free charge engine (task 23.2; Req 8.3, 8.5, 8.6, 8.9, 8.10, 22.3-22.5, RD5,
 * RD6; design "Charge-Engine Computation Flow").
 *
 * <p>Given a billing period, the Society's flats and the in-effect charge-rule versions, it computes
 * one {@link FlatInvoice} per applicable flat. It touches no repository, clock, or security context:
 * identical inputs always produce identical output.
 *
 * <h2>Rule applicability</h2>
 * The period's as-of date is its first day ({@link #asOfDate}). A version is billable in the period
 * when {@code effectiveFrom <= asOfDate} and, for {@link ComputationType#ONE_TIME}, when the period
 * is the first one whose start is on or after {@code effectiveFrom} ({@link #firstBillablePeriod}).
 *
 * <h2>Per rule type (design "Per rule type")</h2>
 * <ul>
 *   <li>{@code EQUAL_PER_UNIT}: {@code amount} is the Society total, split with
 *       {@link Money#allocateEqually} across the applicable flats in flat-id order; residual paisa go
 *       one each to the lowest flat ids, so the per-flat lines sum exactly to the Society total.</li>
 *   <li>{@code AREA_BASED}: {@code amount} is a rate per sq ft; line = {@code rate x areaSqFt}
 *       (DECIMAL128 intermediate). A flat without an area makes the whole run invalid.</li>
 *   <li>{@code FIXED_PER_UNIT}, {@code RECURRING}: {@code amount} per flat, each period while
 *       effective.</li>
 *   <li>{@code ONE_TIME}: {@code amount} per flat, only in the first billable period.</li>
 * </ul>
 *
 * <h2>Discounts and adjustments (Req 8.3, 8.10)</h2>
 * Applied to the rule's rounded charge as explicit lines, in this order: a {@code PERCENT} discount
 * is {@code round(charge x value / 100)}, a {@code FIXED} discount is {@code value}, either clamped to
 * the charge; then a positive adjustment adds an {@code ADJUSTMENT_INCREASE} line and a negative one
 * an {@code ADJUSTMENT_DECREASE} line clamped to what remains of the charge. Each rule therefore nets
 * to {@code >= 0}, so the invoice total is {@code >= 0}.
 *
 * <h2>Rounding (Req 22.3-22.5, RD6)</h2>
 * Each line is rounded exactly once with {@link Money#roundLine} (allocated equal shares are already
 * whole paisa); the total is the exact signed sum of the rounded lines via {@link Money#sumLines}.
 */
final class ChargeEngine {

    static final String INTERMEDIATE_PRECISION = "34 significant digits, HALF_UP";
    static final String ROUNDING_POLICY = "HALF_UP to 2 decimals, once per line";
    static final String EQUAL_ALLOCATION = "equal split; residual paisa one each to the lowest flat ids";
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private ChargeEngine() {
    }

    /** A flat to bill. {@code areaSqFt} may be {@code null} when not recorded. */
    record FlatInput(UUID id, String identifier, BigDecimal areaSqFt) {
        FlatInput {
            Objects.requireNonNull(id, "id");
        }
    }

    /** The terms of one in-effect charge-rule version, plus the rule's name for line descriptions. */
    record RuleTerms(
            UUID versionId,
            UUID chargeRuleId,
            String ruleName,
            ComputationType computationType,
            BigDecimal amount,
            Map<String, Object> params,
            LocalDate effectiveFrom,
            DiscountType discountType,
            BigDecimal discountValue,
            BigDecimal adjustmentAmount,
            String adjustmentReason) {

        RuleTerms {
            Objects.requireNonNull(versionId, "versionId");
            Objects.requireNonNull(chargeRuleId, "chargeRuleId");
            Objects.requireNonNull(computationType, "computationType");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(effectiveFrom, "effectiveFrom");
            params = params == null ? Map.of() : params;
        }
    }

    /** One computed line: a non-negative, whole-paisa magnitude whose direction is {@code type}. */
    record Line(int lineNo, InvoiceLineType type, String description, BigDecimal amount, UUID ruleVersionId,
                Map<String, Object> calcInput) {

        BigDecimal signedAmount() {
            return type.signed(amount);
        }
    }

    /** The computed invoice of one flat. {@code total == sum(signed lines)} exactly. */
    record FlatInvoice(UUID flatId, List<Line> lines, BigDecimal total, Map<String, Object> ruleSnapshot) {
    }

    /** The date whose in-effect versions govern {@code period}: its first day. */
    static LocalDate asOfDate(YearMonth period) {
        return period.atDay(1);
    }

    /** The first period whose start is on or after {@code effectiveFrom}. */
    static YearMonth firstBillablePeriod(LocalDate effectiveFrom) {
        YearMonth month = YearMonth.from(effectiveFrom);
        return effectiveFrom.getDayOfMonth() == 1 ? month : month.plusMonths(1);
    }

    /** Whether {@code rule} contributes to invoices of {@code period}. */
    static boolean isBillable(RuleTerms rule, YearMonth period) {
        if (rule.effectiveFrom().isAfter(asOfDate(period))) {
            return false;
        }
        return rule.computationType() != ComputationType.ONE_TIME
                || firstBillablePeriod(rule.effectiveFrom()).equals(period);
    }

    /**
     * Computes the invoices of {@code period}. Returns an empty list when there are no flats or no
     * billable rule (no applicable flats, Req 8.8).
     *
     * @throws ValidationException if a billable area-based rule meets a flat without an area
     */
    static List<FlatInvoice> compute(YearMonth period, List<FlatInput> flats, List<RuleTerms> rules) {
        Objects.requireNonNull(period, "period");
        List<RuleTerms> billable = rules.stream()
                .filter(r -> isBillable(r, period))
                .sorted(Comparator.comparing((RuleTerms r) -> r.ruleName() == null ? "" : r.ruleName())
                        .thenComparing(r -> r.chargeRuleId().toString()))
                .toList();
        List<FlatInput> ordered = flats.stream().sorted(Comparator.comparing(f -> f.id().toString())).toList();
        if (billable.isEmpty() || ordered.isEmpty()) {
            return List.of();
        }
        requireAreas(ordered, billable);

        int n = ordered.size();
        Map<UUID, List<BigDecimal>> equalShares = new HashMap<>();
        for (RuleTerms r : billable) {
            if (r.computationType() == ComputationType.EQUAL_PER_UNIT) {
                equalShares.put(r.versionId(), Money.allocateEqually(r.amount(), n));
            }
        }

        List<Map<String, Object>> ruleSnapshots = billable.stream().map(ChargeEngine::ruleSnapshot).toList();
        List<FlatInvoice> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            FlatInput flat = ordered.get(i);
            List<Line> lines = new ArrayList<>();
            for (RuleTerms rule : billable) {
                addRuleLines(lines, period, flat, i, n, rule, equalShares.get(rule.versionId()));
            }
            BigDecimal total = Money.sumLines(lines.stream().map(Line::signedAmount).toList());
            if (total.signum() < 0) {
                throw new IllegalStateException("Invoice total must never be negative");
            }
            out.add(new FlatInvoice(flat.id(), List.copyOf(lines), total,
                    invoiceSnapshot(period, flat, n, ruleSnapshots, total)));
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ lines

    private static void addRuleLines(List<Line> lines, YearMonth period, FlatInput flat, int index, int flatCount,
                                     RuleTerms rule, List<BigDecimal> shares) {
        Map<String, Object> calc = base(rule, period);
        BigDecimal charge;
        switch (rule.computationType()) {
            case EQUAL_PER_UNIT -> {
                charge = Money.roundLine(shares.get(index)); // already whole paisa: exact
                calc.put("societyTotal", plain(rule.amount()));
                calc.put("applicableFlatCount", flatCount);
                calc.put("exactShare", plain(Money.divide(rule.amount(), BigDecimal.valueOf(flatCount))));
                calc.put("allocation", EQUAL_ALLOCATION);
            }
            case AREA_BASED -> {
                BigDecimal exact = Money.multiply(rule.amount(), flat.areaSqFt());
                charge = Money.roundLine(exact);
                calc.put("ratePerSqFt", plain(rule.amount()));
                calc.put("areaSqFt", plain(flat.areaSqFt()));
                calc.put("exactAmount", plain(exact));
            }
            case FIXED_PER_UNIT, RECURRING, ONE_TIME -> {
                charge = Money.roundLine(rule.amount());
                calc.put("amountPerFlat", plain(rule.amount()));
            }
            default -> throw new IllegalStateException("Unsupported computation type " + rule.computationType());
        }
        calc.put("lineAmount", plain(charge));
        lines.add(new Line(lines.size() + 1, InvoiceLineType.CHARGE, describe(rule, null), charge,
                rule.versionId(), freeze(calc)));

        BigDecimal remaining = charge;
        if (rule.discountType() != null) {
            BigDecimal computed = rule.discountType() == DiscountType.PERCENT
                    ? Money.roundLine(Money.share(charge, rule.discountValue(), HUNDRED))
                    : Money.roundLine(rule.discountValue());
            BigDecimal applied = computed.min(remaining);
            Map<String, Object> d = deductionBase(rule, period, charge);
            d.put("discountType", rule.discountType().code());
            d.put("discountValue", plain(rule.discountValue()));
            d.put("computedDiscount", plain(computed));
            d.put("clamped", applied.compareTo(computed) != 0);
            d.put("reason", rule.adjustmentReason());
            d.put("lineAmount", plain(applied));
            lines.add(new Line(lines.size() + 1, InvoiceLineType.DISCOUNT, describe(rule, "discount"), applied,
                    rule.versionId(), freeze(d)));
            remaining = remaining.subtract(applied);
        }

        if (rule.adjustmentAmount() != null && rule.adjustmentAmount().signum() != 0) {
            BigDecimal requested = Money.roundLine(rule.adjustmentAmount().abs());
            boolean increase = rule.adjustmentAmount().signum() > 0;
            BigDecimal applied = increase ? requested : requested.min(remaining);
            Map<String, Object> a = deductionBase(rule, period, charge);
            a.put("adjustmentAmount", plain(rule.adjustmentAmount()));
            a.put("clamped", applied.compareTo(requested) != 0);
            a.put("reason", rule.adjustmentReason());
            a.put("lineAmount", plain(applied));
            lines.add(new Line(lines.size() + 1,
                    increase ? InvoiceLineType.ADJUSTMENT_INCREASE : InvoiceLineType.ADJUSTMENT_DECREASE,
                    describe(rule, "adjustment"), applied, rule.versionId(), freeze(a)));
        }
    }

    private static void requireAreas(List<FlatInput> flats, List<RuleTerms> billable) {
        List<RuleTerms> areaRules = billable.stream()
                .filter(r -> r.computationType() == ComputationType.AREA_BASED).toList();
        if (areaRules.isEmpty()) {
            return;
        }
        List<ApiFieldError> errors = new ArrayList<>();
        for (FlatInput f : flats) {
            if (f.areaSqFt() == null || f.areaSqFt().signum() <= 0) {
                errors.add(new ApiFieldError("flats[" + f.id() + "].areaSqFt", "missing-area",
                        "Flat " + (f.identifier() == null ? f.id() : f.identifier())
                                + " has no area, which an area-based charge rule needs."));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(
                    "Some flats have no recorded area. Add their area before generating invoices.", errors);
        }
    }

    // ------------------------------------------------------------------ snapshots

    private static Map<String, Object> base(RuleTerms rule, YearMonth period) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chargeRuleId", rule.chargeRuleId().toString());
        m.put("ruleVersionId", rule.versionId().toString());
        m.put("computationType", rule.computationType().code());
        m.put("effectiveFrom", rule.effectiveFrom().toString());
        m.put("billingPeriod", period.toString());
        return m;
    }

    private static Map<String, Object> deductionBase(RuleTerms rule, YearMonth period, BigDecimal charge) {
        Map<String, Object> m = base(rule, period);
        m.put("chargeAmount", plain(charge));
        return m;
    }

    private static Map<String, Object> ruleSnapshot(RuleTerms r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("chargeRuleId", r.chargeRuleId().toString());
        m.put("ruleName", r.ruleName());
        m.put("ruleVersionId", r.versionId().toString());
        m.put("computationType", r.computationType().code());
        m.put("amount", plain(r.amount()));
        m.put("params", r.params());
        m.put("effectiveFrom", r.effectiveFrom().toString());
        m.put("discountType", r.discountType() == null ? null : r.discountType().code());
        m.put("discountValue", r.discountValue() == null ? null : plain(r.discountValue()));
        m.put("adjustmentAmount", r.adjustmentAmount() == null ? null : plain(r.adjustmentAmount()));
        m.put("adjustmentReason", r.adjustmentReason());
        return freeze(m);
    }

    private static Map<String, Object> invoiceSnapshot(YearMonth period, FlatInput flat, int flatCount,
                                                       List<Map<String, Object>> rules, BigDecimal total) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", flat.id().toString());
        f.put("identifier", flat.identifier());
        f.put("areaSqFt", flat.areaSqFt() == null ? null : plain(flat.areaSqFt()));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("billingPeriod", period.toString());
        m.put("asOfDate", asOfDate(period).toString());
        m.put("currency", "INR");
        m.put("intermediatePrecision", INTERMEDIATE_PRECISION);
        m.put("rounding", ROUNDING_POLICY);
        m.put("flat", freeze(f));
        m.put("applicableFlatCount", flatCount);
        m.put("rules", rules);
        m.put("total", plain(total));
        return freeze(m);
    }

    private static String describe(RuleTerms rule, String suffix) {
        String name = rule.ruleName() == null || rule.ruleName().isBlank()
                ? rule.computationType().code() : rule.ruleName();
        return suffix == null ? name : name + " (" + suffix + ")";
    }

    private static String plain(BigDecimal v) {
        return v.toPlainString();
    }

    private static Map<String, Object> freeze(Map<String, Object> m) {
        return Collections.unmodifiableMap(m);
    }
}
