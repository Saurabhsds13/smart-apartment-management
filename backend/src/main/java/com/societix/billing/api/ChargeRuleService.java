package com.societix.billing.api;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Charge-rule configuration of the signed-in user's Society (task 22.1; Req 8.1-8.4, RD5, BR11).
 * This is the charge-rule part of the design's {@code BillingService.configureChargeRule}.
 *
 * <p>All operations require {@code CHARGE_RULE_CONFIGURE} (Society_Admin, Accountant) and are scoped
 * to the current tenant. Changing a rule's terms always ADDS a version; stored versions are never
 * updated or deleted.
 */
public interface ChargeRuleService {

    PageResponse<ChargeRuleView> listChargeRules(int page, int size);

    ChargeRuleView getChargeRule(UUID ruleId);

    /** Creates a rule with its first version (Req 8.1, 8.2, 8.4). */
    ChargeRuleView createChargeRule(String name, ChargeRuleVersionInput firstVersion);

    /** Adds a new version to a rule; prior versions are retained (Req 8.4, BR11). */
    ChargeRuleVersionView addVersion(UUID ruleId, ChargeRuleVersionInput version);

    /** Renames and/or (de)activates a rule. Versions are unaffected. */
    ChargeRuleView updateChargeRule(UUID ruleId, String name, boolean active);

    /** The version of a rule in effect on {@code date}: latest {@code effectiveFrom <= date}. */
    Optional<ChargeRuleVersionView> versionEffectiveOn(UUID ruleId, LocalDate date);

    /** For billing runs: the in-effect version of every ACTIVE rule of the Society on {@code date}. */
    List<ChargeRuleVersionView> activeVersionsEffectiveOn(LocalDate date);
}
