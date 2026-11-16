package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.billing.api.ChargeRuleService;
import com.societix.billing.api.ChargeRuleVersionInput;
import com.societix.billing.api.ChargeRuleVersionView;
import com.societix.billing.api.ChargeRuleView;
import com.societix.billing.api.DiscountType;
import com.societix.common.api.ConflictException;
import com.societix.common.api.Money;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link ChargeRuleService} (task 22.1; Req 8.1-8.4, RD5, BR11, 16.3).
 *
 * <p>Order of operations in every method: arm tenant isolation, resolve the actor and authorize
 * ({@code CHARGE_RULE_CONFIGURE}), then touch data. Writes record an audit entry in the same
 * transaction. Monetary inputs are validated, never rounded: a value that is not a whole number of
 * paisa is rejected (Req 8.2, 8.9).
 */
@Service
class ChargeRuleServiceImpl implements ChargeRuleService {

    /** Business dates (effective dates, "today") are Indian Standard Time (Req 23.1). */
    static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");

    private static final String NOT_FOUND = "The requested resource was not found.";
    private static final int MAX_NAME = 100;
    private static final int MAX_REASON = 500;
    private static final int MAX_PARAMS_JSON = 4000;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final ChargeRuleRepository rules;
    private final ChargeRuleVersionRepository versions;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    ChargeRuleServiceImpl(
            ChargeRuleRepository rules,
            ChargeRuleVersionRepository versions,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.rules = rules;
        this.versions = versions;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ChargeRuleView> listChargeRules(int page, int size) {
        enter();
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size), Sort.by("name"));
        Page<ChargeRule> result = rules.findBySocietyId(societyId, pageable);
        Map<UUID, List<ChargeRuleVersion>> byRule = result.isEmpty()
                ? Map.of()
                : versions.findBySocietyIdAndChargeRuleIdInOrderByEffectiveFromAsc(
                        societyId, result.getContent().stream().map(ChargeRule::getId).toList())
                        .stream().collect(Collectors.groupingBy(ChargeRuleVersion::getChargeRuleId));
        List<ChargeRuleView> views = result.getContent().stream()
                .map(r -> toView(r, byRule.getOrDefault(r.getId(), List.of())))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public ChargeRuleView getChargeRule(UUID ruleId) {
        enter();
        UUID societyId = tenantContext.currentSocietyId();
        ChargeRule rule = requireRule(societyId, ruleId);
        return toView(rule, history(societyId, rule.getId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ChargeRuleVersionView> versionEffectiveOn(UUID ruleId, LocalDate date) {
        enter();
        UUID societyId = tenantContext.currentSocietyId();
        ChargeRule rule = requireRule(societyId, ruleId);
        if (date == null) {
            throw new ValidationException("date", "required", "A date is required.");
        }
        return effective(societyId, rule.getId(), date).map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChargeRuleVersionView> activeVersionsEffectiveOn(LocalDate date) {
        enter();
        UUID societyId = tenantContext.currentSocietyId();
        if (date == null) {
            throw new ValidationException("date", "required", "A date is required.");
        }
        List<ChargeRuleVersionView> out = new ArrayList<>();
        for (ChargeRule rule : rules.findBySocietyIdAndActiveTrue(societyId)) {
            effective(societyId, rule.getId(), date).map(this::toView).ifPresent(out::add);
        }
        return out;
    }

    // ------------------------------------------------------------------ writes

    @Override
    @Transactional
    public ChargeRuleView createChargeRule(String name, ChargeRuleVersionInput firstVersion) {
        Actor actor = enter();
        UUID societyId = tenantContext.currentSocietyId();
        String cleanName = requireName(name);
        ValidVersion terms = validate(firstVersion);
        if (rules.existsBySocietyIdAndNameIgnoreCase(societyId, cleanName)) {
            throw duplicateName();
        }
        ChargeRule rule = new ChargeRule(societyId, cleanName);
        try {
            rules.saveAndFlush(rule);
        } catch (DataIntegrityViolationException race) {
            throw duplicateName();
        }
        ChargeRuleVersion version = saveVersion(terms.toEntity(societyId, rule.getId(), actor.userId()));
        Map<String, Object> after = ruleSummary(rule);
        after.put("version", versionSummary(version));
        record(actor, societyId, "CHARGE_RULE_CREATED", "ChargeRule", rule.getId(), null, after);
        return toView(rule, List.of(version));
    }

    @Override
    @Transactional
    public ChargeRuleVersionView addVersion(UUID ruleId, ChargeRuleVersionInput input) {
        Actor actor = enter();
        UUID societyId = tenantContext.currentSocietyId();
        ChargeRule rule = requireRule(societyId, ruleId);
        ValidVersion terms = validate(input);
        if (versions.existsBySocietyIdAndChargeRuleIdAndEffectiveFrom(societyId, rule.getId(), terms.effectiveFrom())) {
            throw duplicateEffectiveDate();
        }
        Map<String, Object> before = effective(societyId, rule.getId(), terms.effectiveFrom())
                .map(ChargeRuleServiceImpl::versionSummary).orElse(null);
        ChargeRuleVersion version = saveVersion(terms.toEntity(societyId, rule.getId(), actor.userId()));
        Map<String, Object> after = versionSummary(version);
        after.put("chargeRuleId", rule.getId());
        record(actor, societyId, "CHARGE_RULE_VERSION_ADDED", "ChargeRuleVersion", version.getId(), before, after);
        return toView(version);
    }

    @Override
    @Transactional
    public ChargeRuleView updateChargeRule(UUID ruleId, String name, boolean active) {
        Actor actor = enter();
        UUID societyId = tenantContext.currentSocietyId();
        ChargeRule rule = requireRule(societyId, ruleId);
        String cleanName = requireName(name);
        if (rules.existsBySocietyIdAndNameIgnoreCaseAndIdNot(societyId, cleanName, rule.getId())) {
            throw duplicateName();
        }
        Map<String, Object> before = ruleSummary(rule);
        rule.update(cleanName, active);
        try {
            rules.saveAndFlush(rule);
        } catch (DataIntegrityViolationException race) {
            throw duplicateName();
        }
        record(actor, societyId, "CHARGE_RULE_UPDATED", "ChargeRule", rule.getId(), before, ruleSummary(rule));
        return toView(rule, history(societyId, rule.getId()));
    }

    // ------------------------------------------------------------------ validation

    /** Validated, normalized (scale 2, never rounded) version terms. */
    private record ValidVersion(ChargeRuleVersionInput in, BigDecimal amount, String paramsJson,
                                BigDecimal discountValue, BigDecimal adjustmentAmount, String reason) {

        LocalDate effectiveFrom() {
            return in.effectiveFrom();
        }

        ChargeRuleVersion toEntity(UUID societyId, UUID ruleId, UUID userId) {
            return new ChargeRuleVersion(societyId, ruleId, in.computationType(), amount, paramsJson,
                    in.effectiveFrom(), in.discountType(), discountValue, adjustmentAmount, reason, userId);
        }
    }

    private ValidVersion validate(ChargeRuleVersionInput in) {
        if (in == null) {
            throw new ValidationException("version", "required", "Charge rule terms are required.");
        }
        if (in.computationType() == null) {
            throw new ValidationException("computationType", "required", "A computation type is required.");
        }
        BigDecimal amount = requireWholePaisa("amount", in.amount(), true);
        if (amount.signum() <= 0) {
            throw new ValidationException("amount", "positive", "Amount must be greater than zero.");
        }
        if (in.effectiveFrom() == null) {
            throw new ValidationException("effectiveFrom", "required", "An effective date is required.");
        }
        String paramsJson = paramsJson(in.params());

        BigDecimal discountValue = null;
        if (in.discountType() == null) {
            if (in.discountValue() != null) {
                throw new ValidationException("discountType", "required", "A discount type is required with a discount value.");
            }
        } else {
            discountValue = requireWholePaisa("discountValue", in.discountValue(), true);
            if (discountValue.signum() <= 0) {
                throw new ValidationException("discountValue", "positive", "Discount must be greater than zero.");
            }
            if (in.discountType() == DiscountType.PERCENT && discountValue.compareTo(HUNDRED) > 0) {
                throw new ValidationException("discountValue", "range", "A percentage discount must be at most 100.");
            }
        }

        BigDecimal adjustment = requireWholePaisa("adjustmentAmount", in.adjustmentAmount(), false);
        if (adjustment != null && adjustment.signum() == 0) {
            throw new ValidationException("adjustmentAmount", "non-zero", "An adjustment must not be zero.");
        }

        String reason = trimToNull(in.adjustmentReason());
        boolean hasAdjustment = discountValue != null || adjustment != null;
        if (hasAdjustment && (reason == null || reason.length() > MAX_REASON)) {
            throw new ValidationException("adjustmentReason", "length",
                    "A reason of 1 to " + MAX_REASON + " characters is required for a discount or adjustment.");
        }
        if (!hasAdjustment && reason != null) {
            throw new ValidationException("adjustmentReason", "unexpected",
                    "A reason is only allowed with a discount or adjustment.");
        }
        return new ValidVersion(in, amount, paramsJson, discountValue, adjustment, reason);
    }

    /**
     * Rejects (never rounds) a value with more than two decimal places, i.e. not a whole number of
     * paisa (Req 8.2, 8.9), or one that exceeds NUMERIC(19,2). Returns the value at scale 2.
     */
    static BigDecimal requireWholePaisa(String field, BigDecimal value, boolean required) {
        return Money.requireWholePaisa(field, value, required);
    }

    private String paramsJson(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return "{}";
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(params);
        } catch (JsonProcessingException e) {
            throw new ValidationException("params", "invalid", "Parameters must be a JSON object.");
        }
        if (json.length() > MAX_PARAMS_JSON) {
            throw new ValidationException("params", "length", "Parameters are too large.");
        }
        return json;
    }

    private static String requireName(String name) {
        String v = trimToNull(name);
        if (v == null || v.length() > MAX_NAME) {
            throw new ValidationException("name", "length", "Must be between 1 and " + MAX_NAME + " characters.");
        }
        return v;
    }

    // ------------------------------------------------------------------ helpers

    /** Arms isolation and requires CHARGE_RULE_CONFIGURE (Society_Admin, Accountant). */
    private Actor enter() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.CHARGE_RULE_CONFIGURE);
        return actor;
    }

    private ChargeRule requireRule(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return rules.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private List<ChargeRuleVersion> history(UUID societyId, UUID ruleId) {
        return versions.findBySocietyIdAndChargeRuleIdOrderByEffectiveFromAsc(societyId, ruleId);
    }

    private Optional<ChargeRuleVersion> effective(UUID societyId, UUID ruleId, LocalDate date) {
        return versions.findFirstBySocietyIdAndChargeRuleIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                societyId, ruleId, date);
    }

    private ChargeRuleVersion saveVersion(ChargeRuleVersion v) {
        try {
            return versions.saveAndFlush(v);
        } catch (DataIntegrityViolationException race) {
            throw duplicateEffectiveDate(); // concurrent change hit uq_charge_rule_versions_rule_effective
        }
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(BUSINESS_ZONE));
    }

    private ChargeRuleView toView(ChargeRule rule, List<ChargeRuleVersion> history) {
        LocalDate today = today();
        List<ChargeRuleVersionView> views = history.stream().map(this::toView).toList();
        ChargeRuleVersionView current = null;
        for (ChargeRuleVersionView v : views) { // ascending: last one not after today wins
            if (!v.effectiveFrom().isAfter(today)) {
                current = v;
            }
        }
        return new ChargeRuleView(rule.getId(), rule.getName(), rule.isActive(), current, views, rule.getCreatedAt());
    }

    private ChargeRuleVersionView toView(ChargeRuleVersion v) {
        return new ChargeRuleVersionView(v.getId(), v.getChargeRuleId(), v.getComputationType(), v.getAmount(),
                parseParams(v.getParams()), v.getEffectiveFrom(), v.getDiscountType(), v.getDiscountValue(),
                v.getAdjustmentAmount(), v.getAdjustmentReason(), v.getCreatedAt());
    }

    private Map<String, Object> parseParams(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored charge-rule params are not a JSON object", e);
        }
    }

    private static Map<String, Object> ruleSummary(ChargeRule r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", r.getName());
        m.put("active", r.isActive());
        return m;
    }

    private static Map<String, Object> versionSummary(ChargeRuleVersion v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("versionId", v.getId());
        m.put("computationType", v.getComputationType().code());
        m.put("amount", v.getAmount().toPlainString());
        m.put("effectiveFrom", v.getEffectiveFrom().toString());
        if (v.getDiscountType() != null) {
            m.put("discountType", v.getDiscountType().code());
            m.put("discountValue", v.getDiscountValue().toPlainString());
        }
        if (v.getAdjustmentAmount() != null) {
            m.put("adjustmentAmount", v.getAdjustmentAmount().toPlainString());
        }
        if (v.getAdjustmentReason() != null) {
            m.put("adjustmentReason", v.getAdjustmentReason());
        }
        return m;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static ValidationException duplicateName() {
        return new ValidationException("name", "duplicate", "A charge rule with this name already exists.");
    }

    private static ConflictException duplicateEffectiveDate() {
        return new ConflictException("This charge rule already has a version effective from that date.");
    }

    private void record(Actor actor, UUID societyId, String action, String targetType, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType(targetType)
                .targetId(targetId.toString())
                .beforeSummary(json(before))
                .afterSummary(json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
