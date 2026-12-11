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
import com.societix.authorization.api.CurrentActor;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.ChildDataHandling;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/** Gap-filling tests for children's-data flags and the termination contributor (task 36.3). */
@DisplayName("Child data flags and compliance data contributor")
class ChildDataAndContributorTest {

    private static final UUID A = UUID.randomUUID();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2025-06-01T10:00:00Z"), ZoneOffset.UTC);

    private final AuditService audit = mock(AuditService.class);
    private final CurrentActor currentActor = mock(CurrentActor.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final SocietyMemberDirectory members = mock(SocietyMemberDirectory.class);
    private final ChildDataFlagRepository flagRepo = mock(ChildDataFlagRepository.class);
    private ChildDataServiceImpl service;

    @BeforeEach
    void setUp() {
        when(tenantContext.currentSocietyId()).thenReturn(A);
        when(flagRepo.saveAndFlush(any(ChildDataFlag.class))).thenAnswer(i -> i.getArgument(0));
        service = new ChildDataServiceImpl(flagRepo, members, mock(TenantDataScope.class), tenantContext,
                currentActor, new com.societix.authorization.internal.AuthorizationServiceImpl(), audit, CLOCK);
    }

    private Actor as(MembershipRole role) {
        Actor actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(A), Set.of(), false);
        when(currentActor.require()).thenReturn(actor);
        return actor;
    }

    @Test
    void adminFlagsActiveMemberAndItIsAudited() {
        Actor admin = as(MembershipRole.SOCIETY_ADMIN);
        UUID child = UUID.randomUUID();
        when(members.isActiveMember(A, child)).thenReturn(true);
        when(flagRepo.findBySocietyIdAndSubjectUserId(A, child)).thenReturn(Optional.empty());

        var flag = service.flag(child, ChildDataHandling.RESTRICT_PROCESSING);

        assertThat(flag.handling()).isEqualTo(ChildDataHandling.RESTRICT_PROCESSING);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(ChildDataServiceImpl.FLAGGED);
        assertThat(entry.getValue().actorUserId()).isEqualTo(admin.userId());
    }

    @Test
    void reflaggingReconfiguresExistingFlag() {
        as(MembershipRole.SOCIETY_ADMIN);
        UUID child = UUID.randomUUID();
        when(members.isActiveMember(A, child)).thenReturn(true);
        ChildDataFlag existing = new ChildDataFlag(A, child, ChildDataHandling.RESTRICT_PROCESSING,
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        when(flagRepo.findBySocietyIdAndSubjectUserId(A, child)).thenReturn(Optional.of(existing));

        service.flag(child, ChildDataHandling.GUARDIAN_CONSENT_REQUIRED);

        assertThat(existing.getHandling()).isEqualTo(ChildDataHandling.GUARDIAN_CONSENT_REQUIRED);
    }

    @Test
    void nonMemberOrMissingHandlingIsRejectedWithoutSideEffects() {
        as(MembershipRole.SOCIETY_ADMIN);
        UUID outsider = UUID.randomUUID();
        when(members.isActiveMember(A, outsider)).thenReturn(false);

        assertThatThrownBy(() -> service.flag(outsider, ChildDataHandling.RESTRICT_PROCESSING))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.flag(UUID.randomUUID(), null)).isInstanceOf(ValidationException.class);
        verify(flagRepo, never()).saveAndFlush(any());
        verifyNoInteractions(audit);
    }

    @Test
    void residentCannotFlagUnflagOrList() {
        as(MembershipRole.OWNER);
        UUID child = UUID.randomUUID();
        assertThatThrownBy(() -> service.flag(child, ChildDataHandling.RESTRICT_PROCESSING))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> service.unflag(child)).isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(service::list).isInstanceOf(AuthorizationException.class);
        verifyNoInteractions(audit);
    }

    @Test
    void unflagDeletesAndAuditsAndMissingFlagIsNotFound() {
        as(MembershipRole.SOCIETY_ADMIN);
        UUID child = UUID.randomUUID();
        ChildDataFlag existing = new ChildDataFlag(A, child, ChildDataHandling.RESTRICT_PROCESSING,
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        when(flagRepo.findBySocietyIdAndSubjectUserId(A, child)).thenReturn(Optional.of(existing));

        service.unflag(child);

        verify(flagRepo).delete(existing);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).record(entry.capture());
        assertThat(entry.getValue().action()).isEqualTo(ChildDataServiceImpl.UNFLAGGED);
        assertThatThrownBy(() -> service.unflag(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.unflag(null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void handlingForIsEmptyForNullAndUnflaggedAndPresentWhenFlagged() {
        UUID child = UUID.randomUUID();
        ChildDataFlag existing = new ChildDataFlag(A, child, ChildDataHandling.GUARDIAN_CONSENT_REQUIRED,
                UUID.randomUUID(), OffsetDateTime.now(CLOCK));
        when(flagRepo.findBySocietyIdAndSubjectUserId(A, child)).thenReturn(Optional.of(existing));
        when(flagRepo.findBySocietyIdAndSubjectUserId(A, UUID.fromString("00000000-0000-0000-0000-000000000001")))
                .thenReturn(Optional.empty());

        assertThat(service.handlingFor(null)).isEmpty();
        assertThat(service.handlingFor(UUID.fromString("00000000-0000-0000-0000-000000000001"))).isEmpty();
        assertThat(service.handlingFor(child)).contains(ChildDataHandling.GUARDIAN_CONSENT_REQUIRED);
    }

    @Test
    void contributorExportsAllRecordKindsAndDeletesSumOfRows() {
        GrievanceRepository g = mock(GrievanceRepository.class);
        BreachRecordRepository b = mock(BreachRecordRepository.class);
        ProcessorRecordRepository p = mock(ProcessorRecordRepository.class);
        OffsetDateTime now = OffsetDateTime.now(CLOCK);
        when(g.findAllOf(A)).thenReturn(List.of(new Grievance(A, UUID.randomUUID(), "text", now)));
        when(flagRepo.findAllOf(A)).thenReturn(List.of(new ChildDataFlag(A, UUID.randomUUID(),
                ChildDataHandling.RESTRICT_PROCESSING, UUID.randomUUID(), now)));
        when(b.findOfSociety(A)).thenReturn(List.of(new BreachRecord(A, now.minusHours(1), "s",
                UUID.randomUUID(), now)));
        when(p.findOfSociety(A)).thenReturn(List.of());
        when(g.deleteAllOf(A)).thenReturn(1);
        when(flagRepo.deleteAllOf(A)).thenReturn(2);
        when(b.deleteAllOf(A)).thenReturn(3);
        when(p.deleteAllOf(A)).thenReturn(4);
        var contributor = new ComplianceDataContributor(g, flagRepo, b, p);

        assertThat(contributor.section()).isEqualTo("compliance");
        assertThat(contributor.exportData(A)).extracting(m -> m.get("type"))
                .containsExactly("grievance", "childDataFlag", "breachRecord");
        assertThat(contributor.deleteData(A)).isEqualTo(10);
    }
}
