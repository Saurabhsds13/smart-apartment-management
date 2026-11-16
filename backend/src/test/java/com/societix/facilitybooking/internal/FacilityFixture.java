package com.societix.facilitybooking.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.BookableWindowInput;
import com.societix.facilitybooking.api.FacilityInput;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link FacilityServiceImpl} over a stateful in-memory facility store, the REAL
 * authorization service and Permission Matrix, and a controllable actor/tenant. The repository fake
 * honours the society argument exactly as the real queries do.
 */
final class FacilityFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, Facility> store = new LinkedHashMap<>();
    final AuditService audit = mock(AuditService.class);
    final FacilityRepository facilities = mock(FacilityRepository.class);
    final ObjectMapper objectMapper = new ObjectMapper();
    final FacilityServiceImpl service;

    private Actor actor;

    FacilityFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        lenient().when(facilities.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(f -> f.getSocietyId().equals(i.getArgument(0))));
        lenient().when(facilities.existsBySocietyIdAndNameIgnoreCase(any(), any())).thenAnswer(i ->
                store.values().stream().anyMatch(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getName().equalsIgnoreCase(i.getArgument(1))));
        lenient().when(facilities.existsBySocietyIdAndNameIgnoreCaseAndIdNot(any(), any(), any())).thenAnswer(i ->
                store.values().stream().anyMatch(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getName().equalsIgnoreCase(i.getArgument(1)) && !f.getId().equals(i.getArgument(2))));
        lenient().when(facilities.saveAndFlush(any(Facility.class))).thenAnswer(i -> {
            Facility f = i.getArgument(0);
            store.put(f.getId(), f);
            return f;
        });
        lenient().when(facilities.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i ->
                page(i.getArgument(0), f -> true, i.getArgument(1)));
        lenient().when(facilities.findBySocietyIdAndActiveTrue(any(), any(Pageable.class))).thenAnswer(i ->
                page(i.getArgument(0), Facility::isActive, i.getArgument(1)));
        lenient().when(facilities.findBySocietyIdAndNameContainingIgnoreCase(any(), any(), any(Pageable.class)))
                .thenAnswer(i -> page(i.getArgument(0), nameContains(i.getArgument(1)), i.getArgument(2)));
        lenient().when(facilities.findBySocietyIdAndActiveTrueAndNameContainingIgnoreCase(
                any(), any(), any(Pageable.class))).thenAnswer(i -> page(i.getArgument(0),
                        nameContains((String) i.getArgument(1)).and(Facility::isActive), i.getArgument(2)));

        service = new FacilityServiceImpl(facilities, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, objectMapper);
    }

    private static Predicate<Facility> nameContains(String q) {
        return f -> f.getName().toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT));
    }

    private PageImpl<Facility> page(UUID societyId, Predicate<Facility> filter, Pageable pageable) {
        List<Facility> rows = store.values().stream()
                .filter(f -> f.getSocietyId().equals(societyId))
                .filter(filter)
                .sorted(Comparator.comparing(Facility::getName))
                .toList();
        return new PageImpl<>(rows, pageable, rows.size());
    }

    FacilityFixture actingAs(MembershipRole role) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(SOCIETY_A), Set.of(), false);
        return this;
    }

    /** 06:00-22:00 IST, 30 days ahead, 30-240 minutes in 30-minute slots. */
    static BookableWindowInput window() {
        return new BookableWindowInput("06:00", "22:00", 30, 30, 240, 30);
    }

    static FacilityInput input(String name) {
        return new FacilityInput(name, ApprovalPolicy.AUTO, 20, window());
    }

    /** Seeds a facility that belongs to another Society, directly into the store. */
    Facility seedForeign(String name) {
        Facility f = new Facility(SOCIETY_B, name, ApprovalPolicy.AUTO, 10,
                BookableWindowCodec.toJson(objectMapper, BookableWindow.from(window())));
        store.put(f.getId(), f);
        return f;
    }
}
