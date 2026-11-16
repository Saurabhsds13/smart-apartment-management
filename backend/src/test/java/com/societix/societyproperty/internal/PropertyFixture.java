package com.societix.societyproperty.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.identity.api.MembershipRole;
import com.societix.societyproperty.api.FlatOccupancyCheck;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link PropertyStructureServiceImpl} over stateful in-memory repositories, the REAL
 * authorization service and Permission Matrix, and a controllable actor/tenant. Repository fakes
 * honour the society argument exactly as the real queries do, so cross-tenant behaviour is real.
 */
final class PropertyFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, Building> buildingStore = new LinkedHashMap<>();
    final Map<UUID, Flat> flatStore = new LinkedHashMap<>();
    final Set<UUID> occupiedFlats = new java.util.HashSet<>();
    final AuditService audit = mock(AuditService.class);
    final BuildingRepository buildings = mock(BuildingRepository.class);
    final FlatRepository flats = mock(FlatRepository.class);
    final PropertyStructureServiceImpl service;

    private Actor actor;

    @SuppressWarnings("unchecked")
    PropertyFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        lenient().when(buildings.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(buildingStore.get((UUID) i.getArgument(1)))
                        .filter(b -> b.getSocietyId().equals(i.getArgument(0))));
        lenient().when(buildings.existsBySocietyIdAndNameIgnoreCase(any(), any())).thenAnswer(i ->
                buildingStore.values().stream().anyMatch(b -> b.getSocietyId().equals(i.getArgument(0))
                        && b.getName().equalsIgnoreCase(i.getArgument(1))));
        lenient().when(buildings.existsBySocietyIdAndNameIgnoreCaseAndIdNot(any(), any(), any())).thenAnswer(i ->
                buildingStore.values().stream().anyMatch(b -> b.getSocietyId().equals(i.getArgument(0))
                        && b.getName().equalsIgnoreCase(i.getArgument(1)) && !b.getId().equals(i.getArgument(2))));
        lenient().when(buildings.saveAndFlush(any(Building.class))).thenAnswer(i -> {
            Building b = i.getArgument(0);
            buildingStore.put(b.getId(), b);
            return b;
        });
        lenient().when(buildings.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i -> {
            List<Building> rows = buildingStore.values().stream()
                    .filter(b -> b.getSocietyId().equals(i.getArgument(0)))
                    .sorted(Comparator.comparing(Building::getName)).toList();
            return new PageImpl<>(rows, i.getArgument(1), rows.size());
        });
        org.mockito.Mockito.doAnswer(i -> buildingStore.remove(((Building) i.getArgument(0)).getId()))
                .when(buildings).delete(any(Building.class));

        lenient().when(flats.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(flatStore.get((UUID) i.getArgument(1)))
                        .filter(f -> f.getSocietyId().equals(i.getArgument(0))));
        lenient().when(flats.existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCase(any(), any(), any())).thenAnswer(i ->
                flatStore.values().stream().anyMatch(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getBuildingId().equals(i.getArgument(1))
                        && f.getIdentifier().equalsIgnoreCase(i.getArgument(2))));
        lenient().when(flats.existsBySocietyIdAndBuildingIdAndIdentifierIgnoreCaseAndIdNot(any(), any(), any(), any()))
                .thenAnswer(i -> flatStore.values().stream().anyMatch(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getBuildingId().equals(i.getArgument(1))
                        && f.getIdentifier().equalsIgnoreCase(i.getArgument(2))
                        && !f.getId().equals(i.getArgument(3))));
        lenient().when(flats.saveAndFlush(any(Flat.class))).thenAnswer(i -> {
            Flat f = i.getArgument(0);
            flatStore.put(f.getId(), f);
            return f;
        });
        lenient().when(flats.countBySocietyIdAndBuildingId(any(), any())).thenAnswer(i ->
                flatStore.values().stream().filter(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getBuildingId().equals(i.getArgument(1))).count());
        lenient().when(flats.countByBuilding(any(), any())).thenAnswer(i -> {
            Collection<UUID> ids = i.getArgument(1);
            List<Object[]> rows = new ArrayList<>();
            for (UUID id : ids) {
                long c = flatStore.values().stream().filter(f -> f.getSocietyId().equals(i.getArgument(0))
                        && f.getBuildingId().equals(id)).count();
                if (c > 0) {
                    rows.add(new Object[] {id, c});
                }
            }
            return rows;
        });
        org.mockito.Mockito.doAnswer(i -> flatStore.remove(((Flat) i.getArgument(0)).getId()))
                .when(flats).delete(any(Flat.class));

        ObjectProvider<FlatOccupancyCheck> checks = mock(ObjectProvider.class);
        lenient().when(checks.orderedStream()).thenAnswer(i -> Stream.of((FlatOccupancyCheck) occupiedFlats::contains));

        service = new PropertyStructureServiceImpl(buildings, flats, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, checks, new ObjectMapper());
    }

    PropertyFixture actingAs(MembershipRole role) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(SOCIETY_A), Set.of(), false);
        return this;
    }

    /** Seeds a building that belongs to another Society, directly into the store. */
    Building seedForeignBuilding(String name) {
        Building b = new Building(SOCIETY_B, name, null);
        buildingStore.put(b.getId(), b);
        return b;
    }

    /** Seeds a flat (in a building) that belongs to another Society, directly into the stores. */
    Flat seedForeignFlat(String identifier) {
        Building b = seedForeignBuilding("Foreign " + identifier);
        Flat f = new Flat(SOCIETY_B, b.getId(), identifier, 1, null);
        flatStore.put(f.getId(), f);
        return f;
    }
}
