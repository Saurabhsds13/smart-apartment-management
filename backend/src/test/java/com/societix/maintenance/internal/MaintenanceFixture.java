package com.societix.maintenance.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.data.domain.Page;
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
import com.societix.common.api.NotFoundException;
import com.societix.filestorage.api.FileService;
import com.societix.filestorage.api.FileView;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link MaintenanceRequestServiceImpl} over a stateful in-memory request store, the REAL
 * authorization service and Permission Matrix, and a controllable actor/tenant. The store fakes
 * honour the society argument exactly as the tenant-scoped repository does.
 */
final class MaintenanceFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, MaintenanceRequest> store = new LinkedHashMap<>();
    /** flat id -> owning society. */
    final Map<UUID, UUID> flats = new LinkedHashMap<>();
    /** flat id -> users actively associated with it. */
    final Map<UUID, Set<UUID>> occupants = new HashMap<>();
    /** society id -> (user id -> roles) of active members. */
    final Map<UUID, Map<UUID, Set<MembershipRole>>> memberships = new LinkedHashMap<>();
    final AuditService audit = mock(AuditService.class);
    final NotificationService notifications = mock(NotificationService.class);
    final MaintenanceRequestRepository repo = mock(MaintenanceRequestRepository.class);
    final MaintenanceAttachmentRepository attachmentRepo = mock(MaintenanceAttachmentRepository.class);
    final FileService fileService = mock(FileService.class);
    /** In-memory attachments and stored files. */
    final List<MaintenanceAttachment> attachmentStore = new java.util.ArrayList<>();
    final Map<UUID, FileView> storedFiles = new LinkedHashMap<>();
    final MaintenanceRequestServiceImpl service;

    private Actor actor;

    MaintenanceFixture(MembershipRole role) {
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
        // Mirrors ResidentFlatAssociationCheck: answers for the current society only.
        FlatAssociationCheck associations = (flatId, userId) ->
                Objects.equals(flats.get(flatId), actor.societyId().orElse(null))
                        && occupants.getOrDefault(flatId, Set.of()).contains(userId);

        SocietyMemberDirectory members = mock(SocietyMemberDirectory.class);
        lenient().when(members.isActiveMember(any(), any())).thenAnswer(i ->
                memberships.getOrDefault((UUID) i.getArgument(0), Map.of()).containsKey((UUID) i.getArgument(1)));
        lenient().when(members.hasActiveRole(any(), any(), any())).thenAnswer(i ->
                memberships.getOrDefault((UUID) i.getArgument(0), Map.of())
                        .getOrDefault((UUID) i.getArgument(1), Set.of()).contains((MembershipRole) i.getArgument(2)));
        lenient().when(members.summaries(any(), any())).thenAnswer(i -> {
            Map<UUID, MemberSummary> out = new LinkedHashMap<>();
            Collection<UUID> ids = i.getArgument(1);
            for (UUID id : ids) {
                if (memberships.getOrDefault((UUID) i.getArgument(0), Map.of()).containsKey(id)) {
                    out.put(id, new MemberSummary(id, "Person " + id.toString().substring(0, 4), "p@example.test"));
                }
            }
            return out;
        });

        lenient().when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(store.get((UUID) i.getArgument(1)))
                        .filter(r -> r.getSocietyId().equals(i.getArgument(0))));
        lenient().when(repo.findBySocietyId(any(), any(Pageable.class))).thenAnswer(i ->
                page(r -> r.getSocietyId().equals(i.getArgument(0)), i.getArgument(1)));
        lenient().when(repo.findBySocietyIdAndStatus(any(), any(), any(Pageable.class))).thenAnswer(i ->
                page(r -> r.getSocietyId().equals(i.getArgument(0)) && r.getStatus() == i.getArgument(1),
                        i.getArgument(2)));
        lenient().when(repo.findInvolving(any(), any(), any(Pageable.class))).thenAnswer(i ->
                page(r -> r.getSocietyId().equals(i.getArgument(0)) && involves(r, i.getArgument(1)),
                        i.getArgument(2)));
        lenient().when(repo.findInvolvingWithStatus(any(), any(), any(), any(Pageable.class))).thenAnswer(i ->
                page(r -> r.getSocietyId().equals(i.getArgument(0)) && involves(r, i.getArgument(1))
                        && r.getStatus() == (MaintenanceStatus) i.getArgument(2), i.getArgument(3)));
        lenient().when(repo.saveAndFlush(any(MaintenanceRequest.class))).thenAnswer(i -> {
            MaintenanceRequest r = i.getArgument(0);
            store.put(r.getId(), r);
            return r;
        });

        lenient().when(attachmentRepo.saveAndFlush(any(MaintenanceAttachment.class))).thenAnswer(i -> {
            attachmentStore.add(i.getArgument(0));
            return i.getArgument(0);
        });
        lenient().when(attachmentRepo.findBySocietyIdAndRequestIdOrderByCreatedAtAscIdAsc(any(), any())).thenAnswer(i ->
                attachmentStore.stream().filter(a -> a.getRequestId().equals(i.getArgument(1))).toList());
        lenient().when(attachmentRepo.findBySocietyIdAndRequestIdAndId(any(), any(), any())).thenAnswer(i ->
                attachmentStore.stream().filter(a -> a.getRequestId().equals(i.getArgument(1))
                        && a.getId().equals(i.getArgument(2))).findFirst());
        lenient().when(attachmentRepo.existsBySocietyIdAndRequestIdAndFileId(any(), any(), any())).thenAnswer(i ->
                attachmentStore.stream().anyMatch(a -> a.getRequestId().equals(i.getArgument(1))
                        && a.getFileId().equals(i.getArgument(2))));
        lenient().when(attachmentRepo.countBySocietyIdAndRequestId(any(), any())).thenAnswer(i ->
                attachmentStore.stream().filter(a -> a.getRequestId().equals(i.getArgument(1))).count());
        lenient().doAnswer(i -> attachmentStore.remove((MaintenanceAttachment) i.getArgument(0)))
                .when(attachmentRepo).delete(any(MaintenanceAttachment.class));
        // Mirrors FileServiceImpl: only the uploader reaches an unattached file.
        lenient().when(fileService.get(any())).thenAnswer(i -> {
            FileView f = storedFiles.get((UUID) i.getArgument(0));
            if (f == null || !f.uploadedByUserId().equals(actor.userId())) {
                throw new NotFoundException("The requested resource was not found.");
            }
            return f;
        });
        lenient().when(fileService.getAttached(any())).thenAnswer(i -> storedFiles.get((UUID) i.getArgument(0)));
        lenient().doAnswer(i -> {
            FileView f = storedFiles.get((UUID) i.getArgument(0));
            storedFiles.put(f.id(), new FileView(f.id(), f.originalName(), f.contentType(), f.sizeBytes(),
                    true, f.uploadedByUserId(), f.createdAt()));
            return null;
        }).when(fileService).markAttached(any());
        Clock clock = Clock.fixed(Instant.parse("2025-01-15T10:00:00Z"), ZoneOffset.UTC);
        service = new MaintenanceRequestServiceImpl(repo, attachmentRepo, fileService, properties, associations, members, notifications,
                scope, tenant, current, new AuthorizationServiceImpl(), audit, new ObjectMapper(), clock);
    }

    private static boolean involves(MaintenanceRequest r, UUID userId) {
        return userId.equals(r.getRequestedByUserId()) || userId.equals(r.getAssigneeUserId());
    }

    private Page<MaintenanceRequest> page(Predicate<MaintenanceRequest> p, Pageable pageable) {
        List<MaintenanceRequest> rows = store.values().stream().filter(p)
                .sorted(Comparator.comparing(MaintenanceRequest::getCreatedAt).reversed()).toList();
        return new PageImpl<>(rows, pageable, rows.size());
    }

    MaintenanceFixture actingAs(MembershipRole role, UUID userId) {
        return actingAs(role, userId, SOCIETY_A);
    }

    MaintenanceFixture actingAs(MembershipRole role, UUID userId, UUID society) {
        this.actor = new Actor(userId, Set.of(role), Optional.of(society), Set.of(), false);
        member(society, userId, role);
        return this;
    }

    /** An unattached file uploaded by {@code uploader}. */
    UUID fileBy(UUID uploader) {
        UUID id = UUID.randomUUID();
        storedFiles.put(id, new FileView(id, "photo.png", "image/png", 1234, false, uploader,
                java.time.OffsetDateTime.parse("2025-01-15T09:00:00Z")));
        return id;
    }

    UUID actorId() {
        return actor.userId();
    }

    UUID flatIn(UUID society) {
        UUID id = UUID.randomUUID();
        flats.put(id, society);
        return id;
    }

    /** A flat of society A that {@code userId} occupies. */
    UUID flatOccupiedBy(UUID userId) {
        UUID id = flatIn(SOCIETY_A);
        occupants.computeIfAbsent(id, f -> new HashSet<>()).add(userId);
        return id;
    }

    UUID staffIn(UUID society) {
        UUID id = UUID.randomUUID();
        member(society, id, MembershipRole.MAINTENANCE_STAFF);
        return id;
    }

    void member(UUID society, UUID userId, MembershipRole role) {
        memberships.computeIfAbsent(society, s -> new HashMap<>())
                .computeIfAbsent(userId, u -> new HashSet<>()).add(role);
    }
}
