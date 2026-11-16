package com.societix.resident.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.identity.api.SocietyMemberDirectory.MemberSummary;
import com.societix.resident.api.ResidentRelation;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link ResidentServiceImpl} over a stateful in-memory association store, the REAL
 * authorization service and Permission Matrix, and a controllable actor/tenant. The store fakes
 * honour the society argument (and the partial unique indexes) exactly as the real database does.
 */
final class ResidentFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, ResidentAssociation> store = new LinkedHashMap<>();
    /** flat id -> owning society. */
    final Map<UUID, UUID> flats = new LinkedHashMap<>();
    /** society id -> active member user ids. */
    final Map<UUID, Set<UUID>> memberships = new LinkedHashMap<>();
    final AuditService audit = mock(AuditService.class);
    final ResidentAssociationRepository repo = mock(ResidentAssociationRepository.class);
    final ResidentServiceImpl service;
    final ResidentFlatOccupancyCheck occupancy;

    private Actor actor;

    ResidentFixture(MembershipRole role) {
        actingAs(role, UUID.randomUUID());
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.findFlat(any())).thenAnswer(i -> {
            UUID id = i.getArgument(0);
            return Objects.equals(flats.get(id), actor.societyId().orElse(null))
                    ? Optional.of(new FlatView(id, UUID.randomUUID(), "Tower A", "A-" + id.toString().substring(0, 4), 1, null))
                    : Optional.empty();
        });

        SocietyMemberDirectory members = mock(SocietyMemberDirectory.class);
        lenient().when(members.isActiveMember(any(), any())).thenAnswer(i ->
                memberships.getOrDefault((UUID) i.getArgument(0), Set.of()).contains((UUID) i.getArgument(1)));
        lenient().when(members.summaries(any(), any())).thenAnswer(i -> {
            Map<UUID, MemberSummary> out = new LinkedHashMap<>();
            Collection<UUID> ids = i.getArgument(1);
            for (UUID id : ids) {
                if (memberships.getOrDefault((UUID) i.getArgument(0), Set.of()).contains(id)) {
                    out.put(id, new MemberSummary(id, "Person " + id.toString().substring(0, 4), "p@example.test"));
                }
            }
            return out;
        });
        lenient().when(members.searchActiveMembers(any(), any(), any(int.class))).thenReturn(Set.of());

        lenient().when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(a -> a.getSocietyId().equals(i.getArgument(0))));
        lenient().when(repo.findBySocietyIdAndFlatId(any(), any())).thenAnswer(i ->
                rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))));
        lenient().when(repo.findBySocietyIdAndFlatIdAndEndAtIsNull(any(), any())).thenAnswer(i ->
                rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))
                        && a.isActive()));
        lenient().when(repo.existsBySocietyIdAndFlatIdAndEndAtIsNull(any(), any())).thenAnswer(i ->
                !rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))
                        && a.isActive()).isEmpty());
        lenient().when(repo.existsBySocietyIdAndFlatIdAndRelationAndEndAtIsNull(any(), any(), any())).thenAnswer(i ->
                !rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))
                        && a.getRelation() == i.getArgument(2) && a.isActive()).isEmpty());
        lenient().when(repo.existsBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(any(), any(), any())).thenAnswer(i ->
                !rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))
                        && a.getUserId().equals(i.getArgument(2)) && a.isActive()).isEmpty());
        lenient().when(repo.findBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(any(), any(), any())).thenAnswer(i ->
                rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.getFlatId().equals(i.getArgument(1))
                        && a.getUserId().equals(i.getArgument(2)) && a.isActive()).stream().findFirst());
        lenient().when(repo.findBySocietyIdAndParentAssociationIdAndEndAtIsNull(any(), any())).thenAnswer(i ->
                rows(a -> a.getSocietyId().equals(i.getArgument(0))
                        && i.getArgument(1).equals(a.getParentAssociationId()) && a.isActive()));
        lenient().when(repo.findBySocietyIdAndEndAtIsNull(any(), any(Pageable.class))).thenAnswer(i -> {
            List<ResidentAssociation> r = rows(a -> a.getSocietyId().equals(i.getArgument(0)) && a.isActive());
            return new PageImpl<>(r, i.getArgument(1), r.size());
        });
        lenient().when(repo.saveAndFlush(any(ResidentAssociation.class))).thenAnswer(i -> {
            ResidentAssociation a = i.getArgument(0);
            // Mirror the partial unique indexes (backstop for concurrent writes).
            boolean clash = a.isActive() && store.values().stream().anyMatch(o -> o != a && o.isActive()
                    && o.getFlatId().equals(a.getFlatId())
                    && (o.getUserId().equals(a.getUserId())
                        || (o.getRelation() == ResidentRelation.TENANT && a.getRelation() == ResidentRelation.TENANT)));
            if (clash) {
                throw new DataIntegrityViolationException("ux_resident_associations_*");
            }
            store.put(a.getId(), a);
            return a;
        });

        Clock clock = Clock.fixed(Instant.parse("2025-01-15T10:00:00Z"), ZoneOffset.UTC);
        service = new ResidentServiceImpl(repo, properties, members, scope, tenant, current,
                new AuthorizationServiceImpl(), audit, new ObjectMapper(), clock);
        occupancy = new ResidentFlatOccupancyCheck(repo, scope, tenant);
    }

    private List<ResidentAssociation> rows(Predicate<ResidentAssociation> p) {
        return store.values().stream().filter(p).toList();
    }

    ResidentFixture actingAs(MembershipRole role, UUID userId) {
        this.actor = new Actor(userId, Set.of(role), Optional.of(SOCIETY_A), Set.of(), false);
        return this;
    }

    UUID actorId() {
        return actor.userId();
    }

    UUID flat() {
        return flatIn(SOCIETY_A);
    }

    UUID flatIn(UUID society) {
        UUID id = UUID.randomUUID();
        flats.put(id, society);
        return id;
    }

    UUID member() {
        return memberOf(SOCIETY_A);
    }

    UUID memberOf(UUID society) {
        UUID id = UUID.randomUUID();
        memberships.computeIfAbsent(society, s -> new HashSet<>()).add(id);
        return id;
    }

    /** Registers the current actor as an active member of society A. */
    ResidentFixture actorIsMember() {
        memberships.computeIfAbsent(SOCIETY_A, s -> new HashSet<>()).add(actor.userId());
        return this;
    }

    long activeCount(UUID flatId, ResidentRelation relation) {
        return store.values().stream()
                .filter(a -> a.getFlatId().equals(flatId) && a.getRelation() == relation && a.isActive()).count();
    }
}
