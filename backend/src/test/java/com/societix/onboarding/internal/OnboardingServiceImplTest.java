package com.societix.onboarding.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MemberEmailLookup;
import com.societix.identity.api.MembershipRole;
import com.societix.onboarding.api.ImportKind;
import com.societix.onboarding.api.ImportReport;
import com.societix.onboarding.api.ImportResult;
import com.societix.onboarding.api.OnboardingProgress;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentService;
import com.societix.resident.api.ResidentView;
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/** Unit tests for onboarding progress and CSV imports (task 39.2; Req 4.1, 13.1). */
@DisplayName("Onboarding and data import")
class OnboardingServiceImplTest {

    private static final UUID SOCIETY = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-06-01T10:00:00Z"), ZoneOffset.UTC);

    private final AuditService audit = mock(AuditService.class);
    private final CurrentActor currentActor = mock(CurrentActor.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final TenantDataScope dataScope = mock(TenantDataScope.class);
    private final ImportBatchRepository batches = mock(ImportBatchRepository.class);
    private final AuthorizationService authz = new com.societix.authorization.internal.AuthorizationServiceImpl();
    private final FakeProperty property = new FakeProperty();
    private final FakeResidents residents = new FakeResidents();
    private final Map<String, UUID> members = new HashMap<>();
    private final MemberEmailLookup lookup = new MemberEmailLookup() {
        @Override
        public Map<String, UUID> activeMembersByEmail(UUID societyId, Collection<String> emails) {
            Map<String, UUID> out = new HashMap<>();
            emails.forEach(e -> {
                UUID id = members.get(e.toLowerCase(Locale.ROOT));
                if (id != null) {
                    out.put(e.toLowerCase(Locale.ROOT), id);
                }
            });
            return out;
        }
    };
    private OnboardingServiceImpl service;

    @BeforeEach
    void setUp() {
        when(tenantContext.currentSocietyId()).thenReturn(SOCIETY);
        when(batches.saveAndFlush(any(ImportBatch.class))).thenAnswer(i -> i.getArgument(0));
        service = new OnboardingServiceImpl(property, residents, lookup, batches, dataScope, tenantContext,
                currentActor, authz, audit, CLOCK);
    }

    private Actor as(MembershipRole role) {
        Actor actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(SOCIETY), Set.of(), false);
        when(currentActor.require()).thenReturn(actor);
        return actor;
    }

    private static byte[] csv(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------- flats

    @Test
    void previewReportsPlanWithoutWriting() {
        as(MembershipRole.SOCIETY_ADMIN);
        property.addBuilding("Tower A");
        ImportReport r = service.preview(ImportKind.FLATS, "flats.csv", "text/csv",
                csv("building,flat,floor,area_sq_ft\nTower A,101,1,850.5\nTower B,201,2,\n"));
        assertThat(r.committable()).isTrue();
        assertThat(r.willCreateBuildings()).isEqualTo(1);
        assertThat(r.willCreateRecords()).isEqualTo(2);
        assertThat(property.flats).isEmpty();
        verifyNoInteractions(audit);
        verify(batches, never()).saveAndFlush(any());
    }

    @Test
    void commitCreatesBuildingsAndFlatsAndAuditsTheBatch() {
        Actor admin = as(MembershipRole.SOCIETY_ADMIN);
        ImportResult result = service.commit(ImportKind.FLATS, "flats.csv", "text/csv",
                csv("building,wing,flat,floor\nTower B,North,201,2\ntower b,,202,\n"));
        assertThat(result.createdBuildings()).isEqualTo(1);
        assertThat(result.createdRecords()).isEqualTo(2);
        assertThat(property.buildings).extracting(BuildingView::name).containsExactly("Tower B");
        assertThat(property.buildings.get(0).wing()).isEqualTo("North");
        assertThat(property.flats).extracting(FlatView::identifier).containsExactly("201", "202");
        assertThat(property.flats.get(0).floor()).isEqualTo(2);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(OnboardingServiceImpl.BATCH_COMMITTED);
        assertThat(entry.getValue().actorUserId()).isEqualTo(admin.userId());
        assertThat(entry.getValue().societyId()).isEqualTo(SOCIETY);
    }

    @Test
    void rowErrorsAreReportedAndCommitWritesNothing() {
        as(MembershipRole.SOCIETY_ADMIN);
        property.addBuilding("Tower A");
        property.addFlat("Tower A", "101");
        String file = "building,flat,floor\n"
                + "Tower A,101,1\n"          // already exists
                + "Tower A,102,999\n"        // floor out of range
                + "Tower A,103,1\n"
                + "Tower A,103,1\n"          // duplicate in file
                + ",104,1\n"                 // building missing
                + "=HYPERLINK(1),105,1\n"    // formula injection
                + "Tower A,106\n";           // wrong column count
        ImportReport r = service.preview(ImportKind.FLATS, "f.csv", null, csv(file));
        assertThat(r.committable()).isFalse();
        assertThat(r.errors()).extracting(ImportReport.RowError::row).containsExactly(2, 3, 5, 6, 7, 8);
        assertThat(r.errors()).extracting(ImportReport.RowError::code)
                .containsExactly("duplicate", "range", "duplicate-in-file", "required", "formula", "column-count");
        assertThat(r.errors()).allSatisfy(e -> assertThat(e.message()).doesNotContain("HYPERLINK"));
        assertThatThrownBy(() -> service.commit(ImportKind.FLATS, "f.csv", null, csv(file)))
                .isInstanceOf(ValidationException.class);
        assertThat(property.flats).hasSize(1);
        verifyNoInteractions(audit);
    }

    @Test
    void fileLevelProblemsAreRejected() {
        as(MembershipRole.SOCIETY_ADMIN);
        assertCode(() -> service.preview(ImportKind.FLATS, "f.csv", "text/csv", new byte[0]), "empty");
        assertCode(() -> service.preview(ImportKind.FLATS, "f.xlsx", "text/csv", csv("building,flat\n")), "type");
        assertCode(() -> service.preview(ImportKind.FLATS, "f.csv", "image/png", csv("building,flat\n")), "type");
        assertCode(() -> service.preview(ImportKind.FLATS, "f.csv", "text/csv",
                new byte[(int) com.societix.onboarding.api.ImportLimits.MAX_BYTES + 1]), "too-large");
        assertCode(() -> service.preview(ImportKind.FLATS, "f.csv", "text/csv", csv("building\nA\n")),
                "missing-column");
        assertCode(() -> service.preview(ImportKind.FLATS, "f.csv", "text/csv", csv("building,flat,password\n")),
                "unknown-column");
        assertCode(() -> service.commit(ImportKind.FLATS, "f.csv", "text/csv", csv("building,flat\n")), "no-rows");
    }

    @Test
    void importsRequireTheMatchingPermission() {
        as(MembershipRole.OWNER);
        assertThatThrownBy(() -> service.preview(ImportKind.FLATS, "f.csv", null, csv("building,flat\nA,1\n")))
                .isInstanceOf(AuthorizationException.class);
        as(MembershipRole.FACILITY_MANAGER); // may manage property structure, not residents
        assertThatThrownBy(() -> service.commit(ImportKind.RESIDENTS, "r.csv", null,
                csv("building,flat,email,relation\nA,1,a@b.co,OWNER\n")))
                .isInstanceOf(AuthorizationException.class);
        assertThatCode(() -> service.history()).doesNotThrowAnyException();
        verifyNoInteractions(audit);
    }

    // ------------------------------------------------------------- residents

    @Test
    void residentsImportAssociatesExistingMembersAndValidatesRows() {
        as(MembershipRole.SOCIETY_ADMIN);
        property.addBuilding("Tower A");
        FlatView f101 = property.addFlat("Tower A", "101");
        FlatView f102 = property.addFlat("Tower A", "102");
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        members.put("alice@example.com", alice);
        members.put("bob@example.com", bob);
        members.put("carol@example.com", carol);
        residents.add(f102.id(), carol, ResidentRelation.TENANT);
        String bad = "building,flat,email,relation\n"
                + "Tower A,101,Alice@Example.com,owner\n"
                + "Tower A,999,bob@example.com,OWNER\n"     // no such flat
                + "Tower A,101,nobody@example.com,OWNER\n"  // not a member
                + "Tower A,102,bob@example.com,TENANT\n"    // flat already has a tenant
                + "Tower A,101,bob@example.com,FAMILY\n";   // unsupported relation
        ImportReport r = service.preview(ImportKind.RESIDENTS, "r.csv", "text/csv", csv(bad));
        assertThat(r.errors()).extracting(ImportReport.RowError::code)
                .containsExactly("flat-not-found", "not-a-member", "tenant-exists", "invalid");
        assertThat(r.validRows()).isEqualTo(1);

        ImportResult ok = service.commit(ImportKind.RESIDENTS, "r.csv", "text/csv",
                csv("building,flat,email,relation\nTower A,101,Alice@Example.com,owner\nTower A,101,bob@example.com,TENANT\n"));
        assertThat(ok.createdRecords()).isEqualTo(2);
        assertThat(residents.added).extracting(a -> a.userId() + ":" + a.relation())
                .contains(alice + ":OWNER", bob + ":TENANT");
        assertThat(residents.added).allSatisfy(a -> assertThat(a.flatId()).isNotNull());
        assertThat(residents.added.stream().filter(a -> a.flatId().equals(f101.id())).count()).isEqualTo(2);
    }

    @Test
    void facilityManagerSeesProgressWithoutTheResidentStep() {
        as(MembershipRole.FACILITY_MANAGER);
        assertThat(service.progress().steps()).extracting(OnboardingProgress.Step::key)
                .containsExactly(OnboardingProgress.BUILDINGS, OnboardingProgress.FLATS);
    }

    @Test
    void progressReflectsWhatExists() {
        as(MembershipRole.SOCIETY_ADMIN);
        OnboardingProgress empty = service.progress();
        assertThat(empty.complete()).isFalse();
        property.addBuilding("Tower A");
        FlatView f = property.addFlat("Tower A", "101");
        residents.add(f.id(), UUID.randomUUID(), ResidentRelation.OWNER);
        OnboardingProgress done = service.progress();
        assertThat(done.steps()).allSatisfy(s -> assertThat(s.done()).isTrue());
        assertThat(done.complete()).isTrue();
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
        assertThatThrownBy(call).isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).getFieldErrors().get(0).code()).isEqualTo(code));
    }

    // ------------------------------------------------------------- in-memory collaborators

    /** In-memory property structure of one society, enforcing the same uniqueness as the real service. */
    private static final class FakeProperty implements PropertyStructureService {
        final List<BuildingView> buildings = new ArrayList<>();
        final List<FlatView> flats = new ArrayList<>();

        BuildingView addBuilding(String name) {
            return createBuilding(name, null);
        }

        FlatView addFlat(String building, String identifier) {
            BuildingView b = buildings.stream().filter(x -> x.name().equals(building)).findFirst().orElseThrow();
            return createFlat(b.id(), identifier, null, null);
        }

        @Override
        public PageResponse<BuildingView> listBuildings(String query, int page, int size) {
            int from = Math.min(page * size, buildings.size());
            int to = Math.min(from + size, buildings.size());
            return PageResponse.of(List.copyOf(buildings.subList(from, to)), page, size, buildings.size());
        }

        @Override
        public BuildingView getBuilding(UUID buildingId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public BuildingView createBuilding(String name, String wing) {
            if (buildings.stream().anyMatch(b -> b.name().equalsIgnoreCase(name))) {
                throw new ValidationException("name", "duplicate", "dup");
            }
            BuildingView b = new BuildingView(UUID.randomUUID(), name, wing, 0, OffsetDateTime.now());
            buildings.add(b);
            return b;
        }

        @Override
        public BuildingView updateBuilding(UUID buildingId, String name, String wing) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteBuilding(UUID buildingId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PageResponse<FlatView> listFlats(UUID buildingId, String query, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FlatView createFlat(UUID buildingId, String identifier, Integer floor, BigDecimal areaSqFt) {
            BuildingView b = buildings.stream().filter(x -> x.id().equals(buildingId)).findFirst().orElseThrow();
            if (flats.stream().anyMatch(f -> f.buildingId().equals(buildingId)
                    && f.identifier().equalsIgnoreCase(identifier))) {
                throw new ValidationException("identifier", "duplicate", "dup");
            }
            FlatView f = new FlatView(UUID.randomUUID(), buildingId, b.name(), identifier, floor, areaSqFt);
            flats.add(f);
            return f;
        }

        @Override
        public FlatView updateFlat(UUID flatId, String identifier, Integer floor, BigDecimal areaSqFt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteFlat(UUID flatId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<FlatView> findFlat(UUID flatId) {
            return flats.stream().filter(f -> f.id().equals(flatId)).findFirst();
        }

        @Override
        public List<FlatView> listAllFlats() {
            return List.copyOf(flats);
        }
    }

    /** In-memory resident associations. */
    private static final class FakeResidents implements ResidentService {
        final List<ResidentView> added = new ArrayList<>();

        ResidentView add(UUID flatId, UUID userId, ResidentRelation relation) {
            return addResident(flatId, userId, relation, null);
        }

        @Override
        public ResidentView addResident(UUID flatId, UUID userId, ResidentRelation relation, UUID parent) {
            ResidentView v = new ResidentView(UUID.randomUUID(), flatId, null, null, userId, null, null, relation,
                    parent, OffsetDateTime.now(), null, true);
            added.add(v);
            return v;
        }

        @Override
        public ResidentView endAssociation(UUID flatId, UUID associationId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ResidentView> listFlatResidents(UUID flatId, boolean includeEnded) {
            return added.stream().filter(r -> r.flatId().equals(flatId)).toList();
        }

        @Override
        public PageResponse<ResidentView> directory(String query, int page, int size) {
            return PageResponse.of(List.of(), page, size, added.size());
        }
    }
}