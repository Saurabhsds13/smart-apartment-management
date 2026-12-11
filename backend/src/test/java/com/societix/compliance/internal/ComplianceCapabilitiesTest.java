package com.societix.compliance.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.GrievanceStatus;
import com.societix.compliance.api.GrievanceView;
import com.societix.compliance.api.SocietyDataContributor;
import com.societix.compliance.api.TenantTerminationService.DeletionResult;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietySummary;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;
import com.societix.tenancy.api.TenantJobScope;


/** Unit tests for grievance, breach, processor, and termination capabilities (task 36.2). */
@DisplayName("Compliance capabilities")
class ComplianceCapabilitiesTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-06-01T10:00:00Z"), ZoneOffset.UTC);

    private final AuditService audit = mock(AuditService.class);
    private final CurrentActor currentActor = mock(CurrentActor.class);
    private final SocietyDirectory societies = mock(SocietyDirectory.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final TenantDataScope dataScope = mock(TenantDataScope.class);
    private final AuthorizationService authz = new com.societix.authorization.internal.AuthorizationServiceImpl();
    private final ComplianceScope scope = new ComplianceScope(currentActor, authz, societies);

    private final GrievanceRepository grievanceRepo = mock(GrievanceRepository.class);
    private final BreachRecordRepository breachRepo = mock(BreachRecordRepository.class);
    private final ProcessorRecordRepository processorRepo = mock(ProcessorRecordRepository.class);

    private GrievanceServiceImpl grievances;
    private BreachServiceImpl breaches;
    private ProcessorServiceImpl processors;

    @BeforeEach
    void setUp() {
        when(tenantContext.currentSocietyId()).thenReturn(A);
        when(grievanceRepo.saveAndFlush(any(Grievance.class))).thenAnswer(i -> i.getArgument(0));
        when(breachRepo.saveAndFlush(any(BreachRecord.class))).thenAnswer(i -> i.getArgument(0));
        when(processorRepo.saveAndFlush(any(ProcessorRecord.class))).thenAnswer(i -> i.getArgument(0));
        grievances = new GrievanceServiceImpl(grievanceRepo, dataScope, tenantContext, currentActor,
                authz, audit, CLOCK);
        breaches = new BreachServiceImpl(breachRepo, scope, audit, CLOCK);
        processors = new ProcessorServiceImpl(processorRepo, scope, audit, CLOCK);
    }

    private Actor as(MembershipRole role, UUID society) {
        Actor actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.ofNullable(society), Set.of(), false);
        when(currentActor.require()).thenReturn(actor);
        return actor;
    }

    private Actor asPlatformAdmin() {
        Actor actor = new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), true);
        when(currentActor.require()).thenReturn(actor);
        return actor;
    }

    // ------------------------------------------------------------- grievances

    @Test
    void residentRaisesGrievanceWhichIsPersistedOpenAndAudited() {
        Actor resident = as(MembershipRole.OWNER, A);
        GrievanceView view = grievances.raise("  My data was shared  ");

        assertThat(view.status()).isEqualTo(GrievanceStatus.OPEN);
        assertThat(view.details()).isEqualTo("My data was shared");
        assertThat(view.raisedByUserId()).isEqualTo(resident.userId());
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().societyId()).isEqualTo(A);
        assertThat(entry.getValue().afterSummary()).doesNotContain("shared");
    }

    @Test
    void blankGrievanceIsRejectedWithoutSideEffects() {
        as(MembershipRole.OWNER, A);
        assertThatThrownBy(() -> grievances.raise("   ")).isInstanceOf(ValidationException.class);
        verify(grievanceRepo, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @Test
    void residentCannotHandleGrievances() {
        as(MembershipRole.OWNER, A);
        assertThatThrownBy(() -> grievances.list(null, 0, 20)).isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> grievances.updateStatus(UUID.randomUUID(), GrievanceStatus.RESOLVED, null))
                .isInstanceOf(AuthorizationException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void adminMovesGrievanceForwardAndBackwardsMoveIsConflict() {
        Actor admin = as(MembershipRole.SOCIETY_ADMIN, A);
        Grievance g = new Grievance(A, UUID.randomUUID(), "text", OffsetDateTime.now(CLOCK));
        when(grievanceRepo.findBySocietyIdAndId(A, g.getId())).thenReturn(Optional.of(g));

        GrievanceView view = grievances.updateStatus(g.getId(), GrievanceStatus.RESOLVED, "Fixed");
        assertThat(view.status()).isEqualTo(GrievanceStatus.RESOLVED);
        assertThat(view.handledByUserId()).isEqualTo(admin.userId());
        verify(audit).record(any(AuditEntry.class));

        assertThatThrownBy(() -> grievances.updateStatus(g.getId(), GrievanceStatus.OPEN, null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void grievanceOfAnotherSocietyIsNotFound() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        UUID other = UUID.randomUUID();
        when(grievanceRepo.findBySocietyIdAndId(A, other)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> grievances.get(other)).isInstanceOf(NotFoundException.class);
    }

    // ----------------------------------------------------------------- breach

    @Test
    void societyAdminBreachIsPinnedToOwnSocietyEvenIfAnotherIsRequested() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        var view = breaches.record(B, OffsetDateTime.now(CLOCK).minusHours(1), "Laptop lost");
        assertThat(view.societyId()).isEqualTo(A);
        verify(audit).record(any(AuditEntry.class));
    }

    @Test
    void platformAdminRecordsPlatformWideBreach() {
        asPlatformAdmin();
        var view = breaches.record(null, OffsetDateTime.now(CLOCK).minusHours(1), "Credential leak");
        assertThat(view.societyId()).isNull();
    }

    @Test
    void residentCannotRecordBreachOrProcessor() {
        as(MembershipRole.OWNER, A);
        assertThatThrownBy(() -> breaches.record(null, OffsetDateTime.now(CLOCK), "x"))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> processors.record(null, "Vendor", "Email"))
                .isInstanceOf(AuthorizationException.class);
        verify(breachRepo, never()).saveAndFlush(any());
        verify(processorRepo, never()).saveAndFlush(any());
    }

    @Test
    void futureDetectionTimeIsRejected() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        assertThatThrownBy(() -> breaches.record(null, OffsetDateTime.now(CLOCK).plusDays(1), "x"))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void notificationIsRecordedOnceAndOtherSocietyBreachIsNotFound() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        BreachRecord own = new BreachRecord(A, OffsetDateTime.now(CLOCK).minusHours(2), "s",
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        BreachRecord foreign = new BreachRecord(B, OffsetDateTime.now(CLOCK).minusHours(2), "s",
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        BreachRecord platformWide = new BreachRecord(null, OffsetDateTime.now(CLOCK).minusHours(2), "s",
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        when(breachRepo.findById(own.getId())).thenReturn(Optional.of(own));
        when(breachRepo.findById(foreign.getId())).thenReturn(Optional.of(foreign));
        when(breachRepo.findById(platformWide.getId())).thenReturn(Optional.of(platformWide));

        assertThat(breaches.markNotified(own.getId()).notifiedAt()).isNotNull();
        assertThatThrownBy(() -> breaches.markNotified(own.getId())).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> breaches.markNotified(foreign.getId())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> breaches.markNotified(platformWide.getId())).isInstanceOf(NotFoundException.class);
    }

    @Test
    void societyAdminListsOnlyOwnSocietyRows() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        when(processorRepo.findOfSociety(A)).thenReturn(List.of());
        assertThat(processors.list()).isEmpty();
        verify(processorRepo).findOfSociety(A);
        verify(processorRepo, never()).findAllNewestFirst();
    }

    @Test
    void processorRecordRequiresVendorAndPurpose() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        assertThatThrownBy(() -> processors.record(null, " ", ""))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.getFieldErrors()).hasSize(2));
        var ok = processors.record(null, "Mail Co", "Transactional email");
        assertThat(ok.societyId()).isEqualTo(A);
    }

    // ------------------------------------------------------------ termination

    private TenantTerminationServiceImpl termination(SocietyDataContributor... contributors) {
        TenantJobScope jobScope = new TenantJobScope() {
            @Override
            public <T> T callInSociety(UUID societyId, Supplier<T> work) {
                return work.get();
            }
        };
        return new TenantTerminationServiceImpl(List.of(contributors), societies, jobScope, currentActor,
                authz, audit, CLOCK);
    }

    private static SocietyDataContributor contributor(int rows) {
        return new SocietyDataContributor() {
            @Override
            public String section() {
                return "demo";
            }

            @Override
            public List<Map<String, Object>> exportData(UUID societyId) {
                return List.of(Map.of("k", "v"));
            }

            @Override
            public int deleteData(UUID societyId) {
                return rows;
            }
        };
    }

    @Test
    void societyAdminCannotExportOrDelete() {
        as(MembershipRole.SOCIETY_ADMIN, A);
        var svc = termination(contributor(1));
        assertThatThrownBy(() -> svc.exportSocietyData(A, "r")).isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> svc.deleteSocietyData(A, "r", true)).isInstanceOf(AuthorizationException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void activeSocietyIsNotEligible() {
        asPlatformAdmin();
        when(societies.findById(A)).thenReturn(Optional.of(new SocietySummary(A, "S", true)));
        assertThatThrownBy(() -> termination(contributor(1)).deleteSocietyData(A, "r", true))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void deletionNeedsExportAcknowledgementAndReason() {
        asPlatformAdmin();
        when(societies.findById(A)).thenReturn(Optional.of(new SocietySummary(A, "S", false)));
        var svc = termination(contributor(1));
        assertThatThrownBy(() -> svc.deleteSocietyData(A, "r", false)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> svc.deleteSocietyData(A, " ", true)).isInstanceOf(ValidationException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void suspendedSocietyIsExportedAndDeletedWithAudit() {
        Actor admin = asPlatformAdmin();
        when(societies.findById(A)).thenReturn(Optional.of(new SocietySummary(A, "S", false)));
        var svc = termination(contributor(3));

        var export = svc.exportSocietyData(A, "tenancy ended");
        assertThat(export.sections()).containsKey("demo");
        DeletionResult result = svc.deleteSocietyData(A, "tenancy ended", true);
        assertThat(result.deletedBySection()).containsEntry("demo", 3);

        ArgumentCaptor<AuditEntry> entries = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit, org.mockito.Mockito.times(2)).record(entries.capture());
        assertThat(entries.getAllValues()).extracting(AuditEntry::action)
                .containsExactly(TenantTerminationServiceImpl.EXPORTED, TenantTerminationServiceImpl.DELETED);
        assertThat(entries.getValue().actorUserId()).isEqualTo(admin.userId());
        assertThat(entries.getValue().societyId()).isEqualTo(A);
    }
}