package com.societix.billing.internal;

import static com.societix.billing.internal.ChargeRuleFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.societix.billing.api.ChargeRuleVersionInput;
import com.societix.billing.api.ChargeRuleVersionView;
import com.societix.billing.api.ChargeRuleView;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;

/**
 * Charge-rule validation and versioning (task 22.2; Req 8.2, 8.4). Complements
 * {@link ChargeRuleServiceImplTest}; exercises only the service's public behaviour.
 */
class ChargeRuleValidationTest {

    private static final String REASON = "Committee resolution 12/2025";
    /** 18 integer digits: exceeds NUMERIC(19,2). */
    private static final String TOO_LARGE = "100000000000000000";
    private static final String[] INVALID = {
        "0", "0.00", "-1", "-0.01", "1.001", "0.009", "1E-3", TOO_LARGE, "123456789012345678.5"
    };

    private final ChargeRuleFixture fx = new ChargeRuleFixture(MembershipRole.ACCOUNTANT);

    private static ChargeRuleVersionInput fixed(String amount, LocalDate from) {
        return ChargeRuleVersionInput.of(ComputationType.FIXED_PER_UNIT, new BigDecimal(amount), from);
    }

    private static ChargeRuleVersionInput withDiscount(DiscountType type, BigDecimal value, String reason) {
        return new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT, new BigDecimal("1000"), null, TODAY,
                type, value, null, reason);
    }

    private static ChargeRuleVersionInput withAdjustment(BigDecimal adjustment, String reason) {
        return new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT, new BigDecimal("1000"), null, TODAY,
                null, null, adjustment, reason);
    }

    /** Every invalid value (plus null) for each monetary field. */
    static Stream<Arguments> invalidMonetaryInputs() {
        List<Arguments> out = new ArrayList<>();
        List<String> values = new ArrayList<>(Arrays.asList(INVALID));
        values.add(null);
        for (String raw : values) {
            BigDecimal v = raw == null ? null : new BigDecimal(raw);
            out.add(Arguments.of("amount", raw, new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT, v, null,
                    TODAY, null, null, null, null)));
            if (v != null) { // a null discount value with a type / null adjustment are covered separately
                out.add(Arguments.of("discountValue", raw, withDiscount(DiscountType.FIXED, v, REASON)));
                if (v.signum() < 0 && v.stripTrailingZeros().scale() <= 2
                        && v.precision() - v.scale() <= 17) {
                    continue; // negative adjustments are legitimate (signed)
                }
                out.add(Arguments.of("adjustmentAmount", raw, withAdjustment(v, REASON)));
            }
        }
        out.add(Arguments.of("discountValue", "null with type", withDiscount(DiscountType.PERCENT, null, REASON)));
        out.add(Arguments.of("adjustmentAmount", "-0.001", withAdjustment(new BigDecimal("-0.001"), REASON)));
        out.add(Arguments.of("adjustmentAmount", "-" + TOO_LARGE, withAdjustment(new BigDecimal("-" + TOO_LARGE), REASON)));
        return out.stream();
    }

    @ParameterizedTest(name = "{0} = {1} is rejected on create; nothing stored or audited")
    @MethodSource("invalidMonetaryInputs")
    void invalidMonetaryValueRejectedOnCreate(String field, String raw, ChargeRuleVersionInput input) {
        assertThatThrownBy(() -> fx.service.createChargeRule("Water", input))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
        assertThat(fx.versionStore).isEmpty();
        verify(fx.audit, never()).record(any());
    }

    @ParameterizedTest(name = "{0} = {1} is rejected on addVersion; existing history untouched")
    @MethodSource("invalidMonetaryInputs")
    void invalidMonetaryValueRejectedOnAddVersion(String field, String raw, ChargeRuleVersionInput input) {
        ChargeRuleView rule = fx.service.createChargeRule("Water", fixed("500", TODAY.minusMonths(1)));
        ChargeRuleVersion original = fx.versionStore.values().iterator().next();
        clearInvocations(fx.audit);
        ChargeRuleVersionInput later = new ChargeRuleVersionInput(input.computationType(), input.amount(), null,
                TODAY.plusDays(1), input.discountType(), input.discountValue(), input.adjustmentAmount(),
                input.adjustmentReason());

        assertThatThrownBy(() -> fx.service.addVersion(rule.id(), later)).isInstanceOf(ValidationException.class);
        assertThat(fx.versionStore).containsOnlyKeys(original.getId());
        assertThat(original.getAmount()).isEqualTo(new BigDecimal("500.00"));
        verify(fx.audit, never()).record(any());
    }

    @ParameterizedTest(name = "amount {0} is accepted as {1}")
    @MethodSource("acceptedAmounts")
    void edgeAmountsAccepted(String raw, String stored) {
        ChargeRuleView view = fx.service.createChargeRule("Water", fixed(raw, TODAY));
        BigDecimal amount = view.currentVersion().amount();
        assertThat(amount).isEqualTo(new BigDecimal(stored)); // exact value AND scale 2: no rounding
        assertThat(fx.versionStore.values().iterator().next().getAmount()).isEqualTo(new BigDecimal(stored));
    }

    static Stream<Arguments> acceptedAmounts() {
        return Stream.of(
                Arguments.of("0.01", "0.01"),
                Arguments.of("1E+2", "100.00"),
                Arguments.of("10.10", "10.10"),
                Arguments.of("10.1", "10.10"),
                Arguments.of("99999999999999999.99", "99999999999999999.99"));
    }

    @Test
    @DisplayName("a percentage discount of exactly 100 is accepted; above 100 is rejected")
    void percentDiscountBoundary() {
        assertThatThrownBy(() -> fx.service.createChargeRule("Over",
                withDiscount(DiscountType.PERCENT, new BigDecimal("100.01"), REASON)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("Over",
                withDiscount(DiscountType.PERCENT, new BigDecimal("101"), REASON)))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();

        ChargeRuleVersionView v = fx.service.createChargeRule("Full waiver",
                withDiscount(DiscountType.PERCENT, new BigDecimal("100"), REASON)).currentVersion();
        assertThat(v.discountValue()).isEqualTo(new BigDecimal("100.00"));
        assertThat(v.adjustmentReason()).isEqualTo(REASON);
    }

    @Test
    @DisplayName("a FIXED discount is not capped at 100")
    void fixedDiscountNotCapped() {
        ChargeRuleVersionView v = fx.service.createChargeRule("Rebate",
                withDiscount(DiscountType.FIXED, new BigDecimal("250.50"), REASON)).currentVersion();
        assertThat(v.discountValue()).isEqualTo(new BigDecimal("250.50"));
    }

    @Test
    @DisplayName("a discount value without a discount type is rejected")
    void discountValueWithoutType() {
        ChargeRuleVersionInput in = new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT,
                new BigDecimal("1000"), null, TODAY, null, new BigDecimal("10"), null, REASON);
        assertThatThrownBy(() -> fx.service.createChargeRule("X", in)).isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
    }

    @ParameterizedTest(name = "reason \"{0}\" is not enough for a discount or adjustment")
    @ValueSource(strings = {"", " ", "\t\n"})
    void reasonRequiredWithDiscountOrAdjustment(String blank) {
        assertThatThrownBy(() -> fx.service.createChargeRule("D",
                withDiscount(DiscountType.FIXED, new BigDecimal("10"), blank))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("D",
                withDiscount(DiscountType.FIXED, new BigDecimal("10"), null))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("A",
                withAdjustment(new BigDecimal("-50"), blank))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("A",
                withAdjustment(new BigDecimal("-50"), null))).isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("a reason over 500 characters is rejected")
    void reasonTooLong() {
        assertThatThrownBy(() -> fx.service.createChargeRule("A",
                withAdjustment(new BigDecimal("50"), "r".repeat(501)))).isInstanceOf(ValidationException.class);
        assertThat(fx.service.createChargeRule("B", withAdjustment(new BigDecimal("50"), "r".repeat(500)))
                .currentVersion().adjustmentReason()).hasSize(500);
    }

    @Test
    @DisplayName("a reason without any discount or adjustment is rejected")
    void reasonForbiddenWithoutDiscountOrAdjustment() {
        ChargeRuleVersionInput in = new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT,
                new BigDecimal("1000"), null, TODAY, null, null, null, REASON);
        assertThatThrownBy(() -> fx.service.createChargeRule("X", in)).isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("missing computation type, effective date, or terms are rejected")
    void requiredTermsMissing() {
        assertThatThrownBy(() -> fx.service.createChargeRule("X", null)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("X",
                ChargeRuleVersionInput.of(null, new BigDecimal("10"), TODAY))).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("X",
                ChargeRuleVersionInput.of(ComputationType.RECURRING, new BigDecimal("10"), null)))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
        assertThat(fx.versionStore).isEmpty();
    }

    // ------------------------------------------------------------------ versioning (Req 8.4)

    @Test
    @DisplayName("many added versions are all retained in ascending order; earlier objects are unchanged")
    void manyVersionsRetainedUnchanged() {
        LocalDate first = TODAY.minusMonths(6);
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("1000", first));
        ChargeRuleVersion v1 = fx.versionStore.values().iterator().next();
        BigDecimal v1Amount = v1.getAmount();
        LocalDate v1From = v1.getEffectiveFrom();
        UUID v1Id = v1.getId();

        // Added out of chronological order on purpose.
        fx.service.addVersion(rule.id(), fixed("1300", TODAY.plusMonths(2)));
        fx.service.addVersion(rule.id(), fixed("1100", TODAY.minusMonths(3)));
        fx.service.addVersion(rule.id(), fixed("1200", TODAY));

        ChargeRuleView after = fx.service.getChargeRule(rule.id());
        assertThat(after.versions()).extracting(ChargeRuleVersionView::effectiveFrom)
                .containsExactly(first, TODAY.minusMonths(3), TODAY, TODAY.plusMonths(2));
        assertThat(after.versions()).extracting(ChargeRuleVersionView::amount).containsExactly(
                new BigDecimal("1000.00"), new BigDecimal("1100.00"), new BigDecimal("1200.00"),
                new BigDecimal("1300.00"));
        assertThat(after.versions()).extracting(ChargeRuleVersionView::id).doesNotHaveDuplicates().contains(v1Id);
        assertThat(fx.versionStore).hasSize(4);
        assertThat(fx.versionStore.get(v1Id)).isSameAs(v1);
        assertThat(v1.getAmount()).isEqualTo(v1Amount);
        assertThat(v1.getEffectiveFrom()).isEqualTo(v1From);
        assertThat(after.currentVersion().amount()).isEqualTo(new BigDecimal("1200.00"));
    }

    @Test
    @DisplayName("versionEffectiveOn picks the latest version with effectiveFrom <= date")
    void versionEffectiveOnBoundaries() {
        LocalDate d1 = LocalDate.of(2025, 1, 1);
        LocalDate d2 = LocalDate.of(2025, 4, 1);
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("1000", d1));
        fx.service.addVersion(rule.id(), fixed("1500", d2));
        UUID id = rule.id();
        Function<LocalDate, BigDecimal> amountOn = d -> fx.service.versionEffectiveOn(id, d).orElseThrow().amount();

        assertThat(fx.service.versionEffectiveOn(id, d1.minusDays(1))).isEmpty();
        assertThat(amountOn.apply(d1)).isEqualByComparingTo("1000");
        assertThat(amountOn.apply(d1.plusDays(45))).isEqualByComparingTo("1000");
        assertThat(amountOn.apply(d2.minusDays(1))).isEqualByComparingTo("1000");
        assertThat(amountOn.apply(d2)).isEqualByComparingTo("1500");
        assertThat(amountOn.apply(LocalDate.of(2999, 12, 31))).isEqualByComparingTo("1500");
        assertThatThrownBy(() -> fx.service.versionEffectiveOn(id, null)).isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("a duplicate effective date conflicts and leaves the original version and audit trail intact")
    void duplicateEffectiveDateLeavesOriginal() {
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("2000", TODAY.minusMonths(1)));
        fx.service.addVersion(rule.id(), fixed("2100", TODAY));
        List<ChargeRuleVersion> before = List.copyOf(fx.versionStore.values());
        clearInvocations(fx.audit);

        assertThatThrownBy(() -> fx.service.addVersion(rule.id(), fixed("9999", TODAY)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> fx.service.addVersion(rule.id(), fixed("9999", TODAY.minusMonths(1))))
                .isInstanceOf(ConflictException.class);

        assertThat(fx.versionStore.values()).containsExactlyElementsOf(before);
        assertThat(fx.service.versionEffectiveOn(rule.id(), TODAY).orElseThrow().amount())
                .isEqualByComparingTo("2100");
        assertThat(fx.service.versionEffectiveOn(rule.id(), TODAY.minusMonths(1)).orElseThrow().amount())
                .isEqualByComparingTo("2000");
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("renaming or deactivating a rule does not alter, add, or remove versions")
    void renameAndDeactivateKeepVersions() {
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("2000", TODAY.minusMonths(2)));
        fx.service.addVersion(rule.id(), fixed("2200", TODAY));
        List<ChargeRuleVersionView> before = fx.service.getChargeRule(rule.id()).versions();

        ChargeRuleView renamed = fx.service.updateChargeRule(rule.id(), "Monthly maintenance", true);
        ChargeRuleView off = fx.service.updateChargeRule(rule.id(), "Monthly maintenance", false);

        assertThat(renamed.name()).isEqualTo("Monthly maintenance");
        assertThat(renamed.versions()).isEqualTo(before);
        assertThat(off.versions()).isEqualTo(before);
        assertThat(fx.versionStore).hasSize(2);
        // History stays queryable even while inactive.
        assertThat(fx.service.versionEffectiveOn(rule.id(), TODAY).orElseThrow().amount())
                .isEqualByComparingTo("2200");
    }

    @Test
    @DisplayName("ChargeRuleVersion exposes no public mutators and no public fields")
    void versionEntityHasNoMutators() {
        for (Class<?> c = ChargeRuleVersion.class; c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (Modifier.isPublic(m.getModifiers()) && !Modifier.isStatic(m.getModifiers())) {
                    assertThat(m.getParameterCount()).as("public method %s.%s", c.getSimpleName(), m.getName())
                            .isZero();
                    assertThat(m.getName()).as("public method %s.%s", c.getSimpleName(), m.getName())
                            .doesNotStartWith("set");
                }
            }
            assertThat(Arrays.stream(c.getDeclaredFields())
                    .filter(f -> Modifier.isPublic(f.getModifiers()) && !Modifier.isStatic(f.getModifiers())))
                    .as("public instance fields of %s", c.getSimpleName()).isEmpty();
        }
    }
}
