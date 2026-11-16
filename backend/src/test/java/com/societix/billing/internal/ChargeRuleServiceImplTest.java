package com.societix.billing.internal;

import static com.societix.billing.internal.ChargeRuleFixture.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.ChargeRuleVersionInput;
import com.societix.billing.api.ChargeRuleVersionView;
import com.societix.billing.api.ChargeRuleView;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;

/** Focused unit tests for charge-rule configuration (task 22.1; Req 8.1-8.4). */
class ChargeRuleServiceImplTest {

    private final ChargeRuleFixture fx = new ChargeRuleFixture(MembershipRole.ACCOUNTANT);

    private static ChargeRuleVersionInput fixed(String amount, java.time.LocalDate from) {
        return ChargeRuleVersionInput.of(ComputationType.FIXED_PER_UNIT, new BigDecimal(amount), from);
    }

    @Test
    @DisplayName("creating a rule stores it under the owning society with its first version, audited")
    void createStoresUnderSociety() {
        ChargeRuleView view = fx.service.createChargeRule("  Maintenance ", fixed("2500.5", TODAY.minusDays(14)));

        assertThat(view.name()).isEqualTo("Maintenance");
        assertThat(view.active()).isTrue();
        assertThat(view.versions()).hasSize(1);
        assertThat(view.currentVersion().amount()).isEqualByComparingTo("2500.50");
        assertThat(view.currentVersion().amount().scale()).isEqualTo(2);
        assertThat(fx.ruleStore.get(view.id()).getSocietyId()).isEqualTo(ChargeRuleFixture.SOCIETY_A);
        assertThat(fx.versionStore.values()).allMatch(v -> v.getSocietyId().equals(ChargeRuleFixture.SOCIETY_A));
        verify(fx.audit, times(1)).record(any());
    }

    @ParameterizedTest(name = "amount {0} is rejected and nothing is stored")
    @ValueSource(strings = {"0", "0.00", "-1", "10.005", "0.001"})
    void invalidAmountsRejected(String amount) {
        assertThatThrownBy(() -> fx.service.createChargeRule("Water", fixed(amount, TODAY)))
                .isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
        assertThat(fx.versionStore).isEmpty();
        verify(fx.audit, never()).record(any());
    }

    @Test
    @DisplayName("trailing zeros beyond paisa are not a rounding: 10.500 is accepted as 10.50")
    void trailingZerosAccepted() {
        ChargeRuleView view = fx.service.createChargeRule("Water", fixed("10.500", TODAY));
        assertThat(view.currentVersion().amount()).isEqualTo(new BigDecimal("10.50"));
    }

    @Test
    @DisplayName("changing a rule adds a version; prior versions are retained and selected by effective date")
    void versionsRetained() {
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("2000", TODAY.minusMonths(3)));
        ChargeRuleVersionView v2 = fx.service.addVersion(rule.id(), fixed("2200", TODAY.minusMonths(1)));
        fx.service.addVersion(rule.id(), fixed("2400", TODAY.plusMonths(1)));

        ChargeRuleView after = fx.service.getChargeRule(rule.id());
        assertThat(after.versions()).extracting(ChargeRuleVersionView::amount)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("2000"), new BigDecimal("2200"), new BigDecimal("2400"));
        assertThat(after.currentVersion().id()).isEqualTo(v2.id());
        assertThat(fx.service.versionEffectiveOn(rule.id(), TODAY.minusMonths(2)).orElseThrow().amount())
                .isEqualByComparingTo("2000");
        assertThat(fx.service.versionEffectiveOn(rule.id(), TODAY.minusMonths(4))).isEmpty();
        assertThat(fx.service.activeVersionsEffectiveOn(TODAY.plusMonths(2)))
                .singleElement().satisfies(v -> assertThat(v.amount()).isEqualByComparingTo("2400"));
    }

    @Test
    @DisplayName("a second version on the same effective date is a conflict, never an overwrite")
    void duplicateEffectiveDateConflict() {
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("2000", TODAY));
        assertThatThrownBy(() -> fx.service.addVersion(rule.id(), fixed("2100", TODAY)))
                .isInstanceOf(ConflictException.class);
        assertThat(fx.versionStore).hasSize(1);
        assertThat(fx.versionStore.values().iterator().next().getAmount()).isEqualByComparingTo("2000");
    }

    @Test
    @DisplayName("an authorized discount/adjustment is stored with its mandatory reason")
    void discountAndAdjustment() {
        ChargeRuleVersionInput in = new ChargeRuleVersionInput(ComputationType.AREA_BASED, new BigDecimal("3.25"),
                Map.of("appliesTo", "all"), TODAY, DiscountType.PERCENT, new BigDecimal("10"),
                new BigDecimal("-50.00"), "Committee-approved early-payment rebate");
        ChargeRuleVersionView v = fx.service.createChargeRule("Area charge", in).currentVersion();

        assertThat(v.discountType()).isEqualTo(DiscountType.PERCENT);
        assertThat(v.discountValue()).isEqualByComparingTo("10");
        assertThat(v.adjustmentAmount()).isEqualByComparingTo("-50");
        assertThat(v.params()).containsEntry("appliesTo", "all");
    }

    @Test
    @DisplayName("discounts/adjustments without a reason, or a percent above 100, are rejected")
    void invalidDiscountsRejected() {
        ChargeRuleVersionInput noReason = new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT,
                new BigDecimal("100"), null, TODAY, DiscountType.FIXED, new BigDecimal("10"), null, " ");
        ChargeRuleVersionInput tooMuch = new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT,
                new BigDecimal("100"), null, TODAY, DiscountType.PERCENT, new BigDecimal("100.01"), null, "x");
        ChargeRuleVersionInput subPaisa = new ChargeRuleVersionInput(ComputationType.FIXED_PER_UNIT,
                new BigDecimal("100"), null, TODAY, null, null, new BigDecimal("0.005"), "x");

        assertThatThrownBy(() -> fx.service.createChargeRule("A", noReason)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("B", tooMuch)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> fx.service.createChargeRule("C", subPaisa)).isInstanceOf(ValidationException.class);
        assertThat(fx.ruleStore).isEmpty();
    }

    @Test
    @DisplayName("deactivating a rule keeps its versions and excludes it from billing lookups")
    void deactivate() {
        ChargeRuleView rule = fx.service.createChargeRule("Maintenance", fixed("2000", TODAY));
        ChargeRuleView off = fx.service.updateChargeRule(rule.id(), "Maintenance", false);

        assertThat(off.active()).isFalse();
        assertThat(off.versions()).hasSize(1);
        assertThat(fx.service.activeVersionsEffectiveOn(TODAY)).isEmpty();
    }

    @Test
    @DisplayName("roles without CHARGE_RULE_CONFIGURE are denied before any data access")
    void residentDenied() {
        fx.actingAs(MembershipRole.OWNER);
        assertThatThrownBy(() -> fx.service.createChargeRule("Maintenance", fixed("2000", TODAY)))
                .isInstanceOf(AuthorizationException.class);
        assertThat(fx.ruleStore).isEmpty();
    }

    @Test
    @DisplayName("another society's rule is not found")
    void foreignRuleNotFound() {
        ChargeRule foreign = fx.seedForeignRule("Theirs");
        assertThatThrownBy(() -> fx.service.getChargeRule(foreign.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> fx.service.addVersion(foreign.getId(), fixed("1", TODAY)))
                .isInstanceOf(NotFoundException.class);
        assertThat(fx.versionStore).isEmpty();
    }
}
