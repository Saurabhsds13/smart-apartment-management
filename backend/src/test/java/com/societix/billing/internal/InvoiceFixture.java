package com.societix.billing.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds an {@link InvoiceServiceImpl} over stateful in-memory repositories, the REAL authorization
 * service and Permission Matrix, and a controllable actor/tenant. The invoice store enforces the
 * {@code (society, flat, period)} uniqueness exactly as {@code uq_invoices_society_flat_period}
 * does, rejecting the whole batch, and the line store only ever inserts.
 */
final class InvoiceFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, Invoice> invoiceStore = new LinkedHashMap<>();
    final Map<UUID, InvoiceLine> lineStore = new LinkedHashMap<>();
    final Map<UUID, ChargeRule> ruleStore = new LinkedHashMap<>();
    final Map<UUID, ChargeRuleVersion> versionStore = new LinkedHashMap<>();
    final Map<UUID, FlatView> flats = new LinkedHashMap<>();
    final Map<UUID, UUID> flatSociety = new HashMap<>();
    final Map<UUID, Set<UUID>> residentFlats = new HashMap<>();
    final AuditService audit = mock(AuditService.class);
    final InvoiceServiceImpl service;
    /** Run keys passed to the per-(Society, period) advisory lock, in call order. */
    final List<String> lockedRunKeys = new ArrayList<>();
    /**
     * When true the run-start guard sees no invoices, as if a racing run had not yet committed; only
     * the unique-constraint backstop then stands between the run and a duplicate.
     */
    boolean guardBlind;

    private Actor actor;

    @SuppressWarnings("unchecked")
    InvoiceFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };
        Clock clock = Clock.fixed(Instant.parse("2025-06-15T06:00:00Z"), ZoneOffset.UTC);

        InvoiceRepository invoices = mock(InvoiceRepository.class);
        lenient().when(invoices.saveAllAndFlush(any())).thenAnswer(i -> {
            List<Invoice> batch = new ArrayList<>();
            ((Iterable<Invoice>) i.getArgument(0)).forEach(batch::add);
            Set<String> keys = new HashSet<>();
            for (Invoice inv : invoiceStore.values()) {
                keys.add(key(inv));
            }
            for (Invoice inv : batch) {
                if (!keys.add(key(inv))) {
                    throw new DataIntegrityViolationException("uq_invoices_society_flat_period");
                }
            }
            batch.forEach(inv -> invoiceStore.put(inv.getId(), inv));
            return batch;
        });
        lenient().when(invoices.lockInvoiceRun(anyString())).thenAnswer(i -> {
            lockedRunKeys.add(i.getArgument(0));
            return 1;
        });
        lenient().when(invoices.existsBySocietyIdAndBillingPeriod(any(), anyString())).thenAnswer(i ->
                !guardBlind && invoiceStore.values().stream().anyMatch(inv ->
                        inv.getSocietyId().equals(i.getArgument(0))
                                && inv.getBillingPeriod().toString().equals(i.getArgument(1))));
        lenient().when(invoices.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(invoiceStore.get((UUID) i.getArgument(1)))
                        .filter(inv -> inv.getSocietyId().equals(i.getArgument(0))));
        lenient().when(invoices.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i ->
                page(i.getArgument(1), inv -> inv.getSocietyId().equals(i.getArgument(0))));
        lenient().when(invoices.findBySocietyIdAndBillingPeriod(any(), anyString(), any(Pageable.class))).thenAnswer(i ->
                page(i.getArgument(2), inv -> inv.getSocietyId().equals(i.getArgument(0))
                        && inv.getBillingPeriod().toString().equals(i.getArgument(1))));
        lenient().when(invoices.findBySocietyIdAndFlatIdIn(any(), any(), any(Pageable.class))).thenAnswer(i ->
                page(i.getArgument(2), inv -> inv.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(inv.getFlatId())));
        lenient().when(invoices.findBySocietyIdAndFlatIdInAndBillingPeriod(any(), any(), anyString(), any(Pageable.class)))
                .thenAnswer(i -> page(i.getArgument(3), inv -> inv.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(inv.getFlatId())
                        && inv.getBillingPeriod().toString().equals(i.getArgument(2))));

        InvoiceLineRepository lines = mock(InvoiceLineRepository.class);
        lenient().when(lines.saveAllAndFlush(any())).thenAnswer(i -> {
            List<InvoiceLine> batch = new ArrayList<>();
            ((Iterable<InvoiceLine>) i.getArgument(0)).forEach(batch::add);
            for (InvoiceLine l : batch) {
                if (lineStore.putIfAbsent(l.getId(), l) != null) {
                    throw new IllegalStateException("invoice lines are append-only");
                }
            }
            return batch;
        });
        lenient().when(lines.findBySocietyIdAndInvoiceIdOrderByLineNoAsc(any(), any())).thenAnswer(i ->
                lineStore.values().stream()
                        .filter(l -> l.getSocietyId().equals(i.getArgument(0)) && l.getInvoiceId().equals(i.getArgument(1)))
                        .sorted(Comparator.comparingInt(InvoiceLine::getLineNo)).toList());

        ChargeRuleRepository rules = mock(ChargeRuleRepository.class);
        lenient().when(rules.findBySocietyIdAndActiveTrue(any())).thenAnswer(i ->
                ruleStore.values().stream().filter(r -> r.getSocietyId().equals(i.getArgument(0)) && r.isActive())
                        .toList());
        ChargeRuleVersionRepository versions = mock(ChargeRuleVersionRepository.class);
        lenient().when(versions.findFirstBySocietyIdAndChargeRuleIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                any(), any(), any())).thenAnswer(i -> {
                    LocalDate date = i.getArgument(2);
                    return versionStore.values().stream()
                            .filter(v -> v.getSocietyId().equals(i.getArgument(0))
                                    && v.getChargeRuleId().equals(i.getArgument(1))
                                    && !v.getEffectiveFrom().isAfter(date))
                            .max(Comparator.comparing(ChargeRuleVersion::getEffectiveFrom));
                });

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.listAllFlats()).thenAnswer(i -> flats.values().stream()
                .filter(f -> flatSociety.get(f.id()).equals(actor.societyId().orElseThrow())).toList());
        lenient().when(properties.findFlat(any())).thenAnswer(i -> Optional.ofNullable(flats.get((UUID) i.getArgument(0)))
                .filter(f -> flatSociety.get(f.id()).equals(actor.societyId().orElseThrow())));

        ResidentAudience audience = mock(ResidentAudience.class);
        lenient().when(audience.activeFlatIdsOf(any())).thenAnswer(i ->
                residentFlats.getOrDefault((UUID) i.getArgument(0), Set.of()));

        service = new InvoiceServiceImpl(invoices, lines, rules, versions, properties, audience, scope, tenant,
                current, new AuthorizationServiceImpl(), audit, new ObjectMapper(), clock);
    }

    private static String key(Invoice inv) {
        return inv.getSocietyId() + "|" + inv.getFlatId() + "|" + inv.getBillingPeriod();
    }

    private PageImpl<Invoice> page(Pageable pageable, Predicate<Invoice> filter) {
        List<Invoice> rows = invoiceStore.values().stream().filter(filter)
                .sorted(Comparator.comparing((Invoice inv) -> inv.getBillingPeriod()).reversed()
                        .thenComparing(inv -> inv.getId().toString()))
                .toList();
        int from = (int) Math.min(pageable.getOffset(), rows.size());
        int to = Math.min(from + pageable.getPageSize(), rows.size());
        return new PageImpl<>(rows.subList(from, to), pageable, rows.size());
    }

    Actor actor() {
        return actor;
    }

    InvoiceFixture actingAs(MembershipRole role) {
        return actingAs(role, SOCIETY_A);
    }

    /** Acts as a new user holding {@code role} in {@code society} (the server-derived tenant). */
    InvoiceFixture actingAs(MembershipRole role, UUID society) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    /** A flat in {@code society}. */
    FlatView flat(UUID society, String identifier, String areaSqFt) {
        FlatView f = new FlatView(UUID.randomUUID(), UUID.randomUUID(), "Tower A", identifier, 1,
                areaSqFt == null ? null : new BigDecimal(areaSqFt));
        flats.put(f.id(), f);
        flatSociety.put(f.id(), society);
        return f;
    }

    ChargeRule rule(UUID society, String name) {
        ChargeRule r = new ChargeRule(society, name);
        ruleStore.put(r.getId(), r);
        return r;
    }

    ChargeRuleVersion version(ChargeRule rule, ComputationType type, String amount, LocalDate from) {
        return version(rule, type, amount, from, null, null, null);
    }

    ChargeRuleVersion version(ChargeRule rule, ComputationType type, String amount, LocalDate from,
                              DiscountType discountType, String discountValue, String adjustment) {
        boolean adjusted = discountType != null || adjustment != null;
        ChargeRuleVersion v = new ChargeRuleVersion(rule.getSocietyId(), rule.getId(), type, new BigDecimal(amount),
                "{}", from, discountType, discountValue == null ? null : new BigDecimal(discountValue),
                adjustment == null ? null : new BigDecimal(adjustment), adjusted ? "Approved by committee" : null,
                UUID.randomUUID());
        versionStore.put(v.getId(), v);
        return v;
    }

    /** Makes the current actor an active resident of {@code flatIds}. */
    void residentOf(UUID... flatIds) {
        residentFlats.put(actor.userId(), Set.of(flatIds));
    }
}
