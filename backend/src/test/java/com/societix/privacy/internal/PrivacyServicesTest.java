package com.societix.privacy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MemberPersonalData;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.privacy.api.ConsentView;
import com.societix.privacy.api.DataPrincipalRequestView;
import com.societix.privacy.api.PrivacyNotice;
import com.societix.privacy.api.ProcessingPurpose;
import com.societix.privacy.api.RequestOutcome;
import com.societix.privacy.api.RequestStatus;
import com.societix.privacy.api.RequestType;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/** Consent and data-principal request behaviour (task 36.1; Req 18.5-18.7, 25.1-25.3). */
@DisplayName("Privacy consent and data-principal requests")
class PrivacyServicesTest {

    private static final UUID SOCIETY = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private final Map<UUID, DataPrincipalRequest> requestRows = new HashMap<>();
    private final Map<String, ConsentRecord> consentRows = new HashMap<>();
    private final List<AuditEntry> audited = new java.util.ArrayList<>();
    private MemberPersonalData personalData;
    private Actor actor;
    private UUID resident;
    private UUID admin;
    private ConsentServiceImpl consentService;
    private DataPrincipalRequestServiceImpl requestService;

    @BeforeEach
    void setUp() {
        resident = UUID.randomUUID();
        admin = UUID.randomUUID();
        actor = new Actor(resident, Set.of(MembershipRole.TENANT_RESIDENT), Optional.of(SOCIETY), Set.of(), false);

        DataPrincipalRequestRepository requests = mock(DataPrincipalRequestRepository.class);
        when(requests.saveAndFlush(any(DataPrincipalRequest.class))).thenAnswer(i -> {
            DataPrincipalRequest r = i.getArgument(0);
            requestRows.put(r.getId(), r);
            return r;
        });
        when(requests.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(requestRows.get(i.<UUID>getArgument(1))));
        when(requests.existsBySocietyIdAndSubjectUserIdAndTypeAndStatus(any(), any(), any(), any()))
                .thenAnswer(i -> requestRows.values().stream().anyMatch(r ->
                        r.getSubjectUserId().equals(i.getArgument(1)) && r.getType() == i.getArgument(2)
                                && r.getStatus() == i.getArgument(3)));

        ConsentRecordRepository consents = mock(ConsentRecordRepository.class);
        when(consents.saveAndFlush(any(ConsentRecord.class))).thenAnswer(i -> {
            ConsentRecord c = i.getArgument(0);
            consentRows.put(c.getUserId() + ":" + c.getPurpose(), c);
            return c;
        });
        when(consents.findBySocietyIdAndUserIdAndPurpose(any(), any(), any())).thenAnswer(i ->
                Optional.ofNullable(consentRows.get(i.<UUID>getArgument(1) + ":" + i.getArgument(2))));
        when(consents.findBySocietyIdAndUserIdOrderByPurpose(any(), any())).thenReturn(List.of());

        personalData = mock(MemberPersonalData.class);
        when(personalData.erase(any(), any()))
                .thenReturn(Optional.of(new MemberPersonalData.ErasureResult(true, 1)));
        when(personalData.correctFullName(any(), any(), any())).thenReturn(true);
        when(personalData.export(any(), any())).thenAnswer(i -> Optional.of(new MemberPersonalData.Export(
                i.getArgument(1), "Asha", "asha@example.com", true, List.of("TENANT_RESIDENT"))));

        SocietyMemberDirectory members = mock(SocietyMemberDirectory.class);
        when(members.summaries(any(), any())).thenAnswer(i -> {
            Map<UUID, SocietyMemberDirectory.MemberSummary> m = new HashMap<>();
            for (UUID id : i.<java.util.Collection<UUID>>getArgument(1)) {
                m.put(id, new SocietyMemberDirectory.MemberSummary(id, "N", "e@x"));
            }
            return m;
        });

        TenantContext tenant = mock(TenantContext.class);
        when(tenant.currentSocietyId()).thenReturn(SOCIETY);
        CurrentActor current = () -> actor;
        AuthorizationService authorization = new AuthorizationService() {
            @Override
            public void checkPermission(Actor a, Permission p) {
                if (!a.roles().contains(MembershipRole.SOCIETY_ADMIN)) {
                    throw new AuthorizationException();
                }
            }

            @Override
            public boolean canAccessObject(Actor a, Permission p, com.societix.authorization.api.TenantOwned o) {
                return true;
            }
        };
        AuditService auditService = mock(AuditService.class);
        org.mockito.Mockito.doAnswer(i -> {
            audited.add(i.getArgument(0));
            return null;
        }).when(auditService).record(any(AuditEntry.class));
        PrivacyAuditSupport audit = new PrivacyAuditSupport(auditService, new ObjectMapper());
        Clock clock = Clock.fixed(Instant.parse("2025-06-15T10:00:00Z"), ZoneOffset.UTC);

        consentService = new ConsentServiceImpl(consents, mock(TenantDataScope.class), tenant, current,
                authorization, members, audit, clock);
        requestService = new DataPrincipalRequestServiceImpl(requests, consents, personalData, members,
                mock(TenantDataScope.class), tenant, current, authorization, audit, clock);
    }

    private void actAsAdmin() {
        actor = new Actor(admin, Set.of(MembershipRole.SOCIETY_ADMIN), Optional.of(SOCIETY), Set.of(), false);
    }

    @Test
    @DisplayName("the notice lists every purpose, and consent is recorded against the current notice version")
    void consentRecordedWithNotice() {
        assertThat(consentService.notice().purposes()).hasSize(ProcessingPurpose.values().length);

        ConsentView v = consentService.record(ProcessingPurpose.COMMUNITY_COMMUNICATIONS, PrivacyNotice.CURRENT_VERSION);

        assertThat(v.granted()).isTrue();
        assertThat(v.noticeVersion()).isEqualTo(PrivacyNotice.CURRENT_VERSION);
        assertThat(consentService.isProcessingPermitted(resident, ProcessingPurpose.COMMUNITY_COMMUNICATIONS)).isTrue();
        assertThat(audited).extracting(AuditEntry::action).containsExactly("CONSENT_RECORDED");
    }

    @Test
    @DisplayName("consent-based processing is not permitted before consent or after withdrawal")
    void consentGatesProcessing() {
        ProcessingPurpose p = ProcessingPurpose.RESIDENT_DIRECTORY;
        assertThat(consentService.isProcessingPermitted(resident, p)).isFalse();
        consentService.record(p, PrivacyNotice.CURRENT_VERSION);
        assertThat(consentService.isProcessingPermitted(resident, p)).isTrue();

        ConsentView withdrawn = consentService.withdraw(p);

        assertThat(withdrawn.granted()).isFalse();
        assertThat(withdrawn.withdrawnAt()).isNotNull();
        assertThat(consentService.isProcessingPermitted(resident, p)).isFalse();
        assertThat(consentService.isProcessingPermitted(resident, ProcessingPurpose.BILLING_AND_PAYMENTS)).isTrue();
    }

    @Test
    @DisplayName("an outdated notice version and withdrawal of a non-consent purpose are rejected")
    void invalidConsentInputsRejected() {
        assertThatThrownBy(() -> consentService.record(ProcessingPurpose.RESIDENT_DIRECTORY, "1999-01"))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> consentService.withdraw(ProcessingPurpose.BILLING_AND_PAYMENTS))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("a member records a request about themselves and a duplicate open request conflicts")
    void memberSubmitsOwnRequest() {
        DataPrincipalRequestView v = requestService.submit(null, RequestType.erasure, "please");

        assertThat(v.subjectUserId()).isEqualTo(resident);
        assertThat(v.status()).isEqualTo(RequestStatus.submitted);
        assertThat(audited).extracting(AuditEntry::action).containsExactly("DATA_PRINCIPAL_REQUEST_SUBMITTED");
        assertThatThrownBy(() -> requestService.submit(null, RequestType.erasure, null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("an unauthorized actor cannot raise a request for another member or process one; nothing is erased")
    void unauthorizedActorRejected() {
        DataPrincipalRequestView own = requestService.submit(null, RequestType.erasure, null);

        assertThatThrownBy(() -> requestService.submit(UUID.randomUUID(), RequestType.erasure, null))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> requestService.process(own.id(), RequestOutcome.FULFIL, null))
                .isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> requestService.list(null, 0, 20)).isInstanceOf(AuthorizationException.class);

        verify(personalData, never()).erase(any(), any());
        assertThat(requestRows.get(own.id()).getStatus()).isEqualTo(RequestStatus.submitted);
    }

    @Test
    @DisplayName("an authorized handler fulfils an erasure, keeping financial and audit records, and it is audited")
    void handlerFulfilsErasure() {
        DataPrincipalRequestView own = requestService.submit(null, RequestType.erasure, null);
        actAsAdmin();

        DataPrincipalRequestView done = requestService.process(own.id(), RequestOutcome.FULFIL, "done");

        assertThat(done.status()).isEqualTo(RequestStatus.fulfilled);
        assertThat(done.handledByUserId()).isEqualTo(admin);
        assertThat(done.retained()).isNotEmpty();
        verify(personalData).erase(SOCIETY, resident);
        assertThat(audited).extracting(AuditEntry::action).contains("DATA_PRINCIPAL_REQUEST_FULFILLED");
        assertThatThrownBy(() -> requestService.process(own.id(), RequestOutcome.REJECT, null))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("fulfilling access returns the member's data, a correction updates the name, a rejection changes nothing")
    void accessCorrectionAndRejection() {
        DataPrincipalRequestView access = requestService.submit(null, RequestType.access, null);
        DataPrincipalRequestView correction = requestService.submit(null, RequestType.correction, "Asha K");
        DataPrincipalRequestView erasure = requestService.submit(null, RequestType.erasure, null);
        actAsAdmin();

        DataPrincipalRequestView a = requestService.process(access.id(), RequestOutcome.FULFIL, null);
        requestService.process(correction.id(), RequestOutcome.FULFIL, null);
        DataPrincipalRequestView r = requestService.process(erasure.id(), RequestOutcome.REJECT, "legal hold");

        assertThat(a.export().identity().email()).isEqualTo("asha@example.com");
        verify(personalData).correctFullName(SOCIETY, resident, "Asha K");
        assertThat(r.status()).isEqualTo(RequestStatus.rejected);
        verify(personalData, never()).erase(any(), any());
    }

    @Test
    @DisplayName("a handler cannot fulfil a request about their own account")
    void handlerCannotFulfilOwnRequest() {
        actAsAdmin();
        DataPrincipalRequestView own = requestService.submit(null, RequestType.erasure, null);

        assertThatThrownBy(() -> requestService.process(own.id(), RequestOutcome.FULFIL, null))
                .isInstanceOf(ValidationException.class);
        verify(personalData, never()).erase(any(), any());
    }
}