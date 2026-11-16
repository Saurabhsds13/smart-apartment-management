package com.societix.billing.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link ChargeRuleServiceImpl} over stateful in-memory repositories, the REAL authorization
 * service and Permission Matrix, a controllable actor/tenant, and a fixed clock. Repository fakes
 * honour the society argument exactly as the real queries do, and the version store only ever
 * inserts (mirroring the append-only table).
 */
final class ChargeRuleFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();
    /** "Today" for the fixture: 2025-06-15 (IST). */
    static final LocalDate TODAY = LocalDate.of(2025, 6, 15);

    final Map<UUID, ChargeRule> ruleStore = new LinkedHashMap<>();
    final Map<UUID, ChargeRuleVersion> versionStore = new LinkedHashMap<>();
    final AuditService audit = mock(AuditService.class);
    final ChargeRuleRepository rules = mock(ChargeRuleRepository.class);
    final ChargeRuleVersionRepository versions = mock(ChargeRuleVersionRepository.class);
    final ChargeRuleServiceImpl service;

    private Actor actor;

    ChargeRuleFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };
        Clock clock = Clock.fixed(Instant.parse("2025-06-15T06:00:00Z"), ZoneOffset.UTC);

        lenient().when(rules.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(ruleStore.get((UUID) i.getArgument(1)))
                        .filter(r -> r.getSocietyId().equals(i.getArgument(0))));
        lenient().when(rules.existsBySocietyIdAndNameIgnoreCase(any(), any())).thenAnswer(i ->
                ruleStore.values().stream().anyMatch(r -> r.getSocietyId().equals(i.getArgument(0))
                        && r.getName().equalsIgnoreCase(i.getArgument(1))));
        lenient().when(rules.existsBySocietyIdAndNameIgnoreCaseAndIdNot(any(), any(), any())).thenAnswer(i ->
                ruleStore.values().stream().anyMatch(r -> r.getSocietyId().equals(i.getArgument(0))
                        && r.getName().equalsIgnoreCase(i.getArgument(1)) && !r.getId().equals(i.getArgument(2))));
        lenient().when(rules.saveAndFlush(any(ChargeRule.class))).thenAnswer(i -> {
            ChargeRule r = i.getArgument(0);
            ruleStore.put(r.getId(), r);
            return r;
        });
        lenient().when(rules.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i -> {
            List<ChargeRule> rows = ruleStore.values().stream()
                    .filter(r -> r.getSocietyId().equals(i.getArgument(0)))
                    .sorted(Comparator.comparing(ChargeRule::getName)).toList();
            return new PageImpl<>(rows, i.getArgument(1), rows.size());
        });
        lenient().when(rules.findBySocietyIdAndActiveTrue(any())).thenAnswer(i ->
                ruleStore.values().stream().filter(r -> r.getSocietyId().equals(i.getArgument(0)) && r.isActive())
                        .toList());

        lenient().when(versions.saveAndFlush(any(ChargeRuleVersion.class))).thenAnswer(i -> {
            ChargeRuleVersion v = i.getArgument(0);
            if (versionStore.containsKey(v.getId())) {
                throw new IllegalStateException("versions are append-only");
            }
            versionStore.put(v.getId(), v);
            return v;
        });
        lenient().when(versions.findBySocietyIdAndChargeRuleIdOrderByEffectiveFromAsc(any(), any())).thenAnswer(i ->
                history(i.getArgument(0), List.of((UUID) i.getArgument(1))));
        lenient().when(versions.findBySocietyIdAndChargeRuleIdInOrderByEffectiveFromAsc(any(), any())).thenAnswer(i ->
                history(i.getArgument(0), i.getArgument(1)));
        lenient().when(versions.findFirstBySocietyIdAndChargeRuleIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any())).thenAnswer(i -> {
                    LocalDate date = i.getArgument(2);
                    return history(i.getArgument(0), List.of((UUID) i.getArgument(1))).stream()
                            .filter(v -> !v.getEffectiveFrom().isAfter(date))
                            .reduce((a, b) -> b);
                });
        lenient().when(versions.existsBySocietyIdAndChargeRuleIdAndEffectiveFrom(any(), any(), any())).thenAnswer(i ->
                versionStore.values().stream().anyMatch(v -> v.getSocietyId().equals(i.getArgument(0))
                        && v.getChargeRuleId().equals(i.getArgument(1))
                        && v.getEffectiveFrom().equals(i.getArgument(2))));

        service = new ChargeRuleServiceImpl(rules, versions, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, new ObjectMapper(), clock);
    }

    private List<ChargeRuleVersion> history(UUID societyId, Collection<UUID> ruleIds) {
        return versionStore.values().stream()
                .filter(v -> v.getSocietyId().equals(societyId) && ruleIds.contains(v.getChargeRuleId()))
                .sorted(Comparator.comparing(ChargeRuleVersion::getEffectiveFrom))
                .toList();
    }

    ChargeRuleFixture actingAs(MembershipRole role) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(SOCIETY_A), Set.of(), false);
        return this;
    }

    /** Seeds a rule that belongs to another Society, directly into the store. */
    ChargeRule seedForeignRule(String name) {
        ChargeRule r = new ChargeRule(SOCIETY_B, name);
        ruleStore.put(r.getId(), r);
        return r;
    }
}
