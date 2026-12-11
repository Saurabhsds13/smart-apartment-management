package com.societix.privacy.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MemberPersonalData;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.privacy.api.ConsentView;
import com.societix.privacy.api.DataPrincipalRequestService;
import com.societix.privacy.api.DataPrincipalRequestView;
import com.societix.privacy.api.PersonalDataExport;
import com.societix.privacy.api.RequestOutcome;
import com.societix.privacy.api.RequestStatus;
import com.societix.privacy.api.RequestType;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link DataPrincipalRequestService} (task 36.1; Req 18.5, 18.6, 18.7, 25.3).
 *
 * <p>Order of operations: arm tenant isolation, resolve the actor, authorize, then touch data. An
 * unauthorized actor is rejected before any lookup, so nothing is removed or anonymized (Req 18.7).
 * The request row, the data change, and the audit entry commit in one transaction. Erasure
 * anonymizes the account in place; invoices, payments, and the audit trail are not touched
 * (Req 18.6). LEGAL-REVIEW-PENDING: capability only.
 */
@Service
class DataPrincipalRequestServiceImpl implements DataPrincipalRequestService {

    static final String REQUEST_SUBMITTED = "DATA_PRINCIPAL_REQUEST_SUBMITTED";
    static final String REQUEST_FULFILLED = "DATA_PRINCIPAL_REQUEST_FULFILLED";
    static final String REQUEST_REJECTED = "DATA_PRINCIPAL_REQUEST_REJECTED";

    static final List<String> RETAINED = List.of(
            "Invoices, payments, and the payment ledger",
            "Audit trail",
            "Records held under a legal obligation or legal hold");

    private static final String NOT_FOUND = "The requested resource was not found.";
    private static final int MAX_TEXT = 2000;
    private static final int MAX_NAME = 200;

    private final DataPrincipalRequestRepository requests;
    private final ConsentRecordRepository consents;
    private final MemberPersonalData personalData;
    private final SocietyMemberDirectory members;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final PrivacyAuditSupport audit;
    private final Clock clock;

    DataPrincipalRequestServiceImpl(DataPrincipalRequestRepository requests, ConsentRecordRepository consents,
                                    MemberPersonalData personalData, SocietyMemberDirectory members,
                                    TenantDataScope tenantDataScope, TenantContext tenantContext,
                                    CurrentActor currentActor, AuthorizationService authorization,
                                    PrivacyAuditSupport audit, Clock clock) {
        this.requests = requests;
        this.consents = consents;
        this.personalData = personalData;
        this.members = members;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public DataPrincipalRequestView submit(UUID subjectUserId, RequestType type, String details) {
        tenantDataScope.activate();
        Actor actor = member();
        UUID societyId = tenantContext.currentSocietyId();
        UUID subject = subjectUserId == null ? actor.userId() : subjectUserId;
        if (!subject.equals(actor.userId())) {
            authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        }
        if (type == null) {
            throw new ValidationException("type", "required", "A request type is required.");
        }
        String text = normalize(details);
        validateDetails(type, text);
        if (members.summaries(societyId, List.of(subject)).isEmpty()) {
            throw new NotFoundException(NOT_FOUND);
        }
        if (requests.existsBySocietyIdAndSubjectUserIdAndTypeAndStatus(
                societyId, subject, type, RequestStatus.submitted)) {
            throw new ConflictException("An open request of this type already exists.");
        }
        DataPrincipalRequest request = new DataPrincipalRequest(societyId, subject, actor.userId(), type,
                text, OffsetDateTime.now(clock));
        try {
            request = requests.saveAndFlush(request);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("An open request of this type already exists.");
        }
        audit.record(societyId, actor.userId(), REQUEST_SUBMITTED, "DataPrincipalRequest", request.getId(),
                null, summary(request));
        return toView(request, null, null);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DataPrincipalRequestView> listMine(int page, int size) {
        tenantDataScope.activate();
        Actor actor = member();
        PageRequest pageable = pageable(page, size);
        Page<DataPrincipalRequest> result = requests.findBySocietyIdAndSubjectUserId(
                tenantContext.currentSocietyId(), actor.userId(), pageable);
        return toPage(result, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DataPrincipalRequestView> list(RequestStatus status, int page, int size) {
        tenantDataScope.activate();
        Actor actor = member();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = pageable(page, size);
        Page<DataPrincipalRequest> result = status == null
                ? requests.findBySocietyId(societyId, pageable)
                : requests.findBySocietyIdAndStatus(societyId, status, pageable);
        return toPage(result, pageable);
    }

    @Override
    @Transactional
    public DataPrincipalRequestView process(UUID requestId, RequestOutcome outcome, String note) {
        tenantDataScope.activate();
        Actor actor = member();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        if (outcome == null) {
            throw new ValidationException("outcome", "required", "An outcome is required.");
        }
        String resolution = normalize(note);
        if (resolution != null && resolution.length() > MAX_TEXT) {
            throw new ValidationException("note", "too-long", "The note is too long.");
        }
        if (requestId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        DataPrincipalRequest request = requests.findBySocietyIdAndId(societyId, requestId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        if (request.getStatus() != RequestStatus.submitted) {
            throw new ConflictException("This request has already been handled.");
        }
        UUID subject = request.getSubjectUserId();
        if (outcome == RequestOutcome.FULFIL && subject.equals(actor.userId())) {
            throw new ValidationException("request", "own-account",
                    "A request about your own account must be handled by another administrator.");
        }
        Map<String, Object> before = summary(request);
        PersonalDataExport export = null;
        List<String> retained = null;
        if (outcome == RequestOutcome.FULFIL) {
            switch (request.getType()) {
                case access -> export = export(societyId, subject);
                case correction -> {
                    if (!personalData.correctFullName(societyId, subject, request.getDetails())) {
                        throw new NotFoundException(NOT_FOUND);
                    }
                }
                case erasure -> {
                    personalData.erase(societyId, subject).orElseThrow(() -> new NotFoundException(NOT_FOUND));
                    retained = RETAINED;
                }
                default -> throw new IllegalStateException("Unhandled request type");
            }
        }
        request.resolve(outcome == RequestOutcome.FULFIL ? RequestStatus.fulfilled : RequestStatus.rejected,
                resolution, actor.userId(), OffsetDateTime.now(clock));
        request = requests.saveAndFlush(request);
        audit.record(societyId, actor.userId(),
                outcome == RequestOutcome.FULFIL ? REQUEST_FULFILLED : REQUEST_REJECTED,
                "DataPrincipalRequest", request.getId(), before, summary(request));
        return toView(request, export, retained);
    }

    // ------------------------------------------------------------------ helpers

    private PersonalDataExport export(UUID societyId, UUID subject) {
        MemberPersonalData.Export identity = personalData.export(societyId, subject)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        List<ConsentView> consentViews = consents.findBySocietyIdAndUserIdOrderByPurpose(societyId, subject)
                .stream()
                .map(r -> new ConsentView(r.getUserId(), r.getPurpose(), r.getLawfulGround(),
                        r.getNoticeVersion(), r.isGranted(), r.getGrantedAt(), r.getWithdrawnAt()))
                .toList();
        List<DataPrincipalRequestView> history = requests
                .findBySocietyIdAndSubjectUserIdOrderByCreatedAtDesc(societyId, subject).stream()
                .map(r -> toView(r, null, null)).toList();
        return new PersonalDataExport(identity, consentViews, history);
    }

    private Actor member() {
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty() || actor.roles().isEmpty()) {
            throw new AuthorizationException();
        }
        return actor;
    }

    private static String normalize(String text) {
        if (text == null) {
            return null;
        }
        String t = text.strip();
        return t.isEmpty() ? null : t;
    }

    private static void validateDetails(RequestType type, String text) {
        if (text != null && text.length() > MAX_TEXT) {
            throw new ValidationException("details", "too-long", "The details are too long.");
        }
        if (type == RequestType.correction) {
            if (text == null) {
                throw new ValidationException("details", "required", "Enter the corrected name.");
            }
            if (text.length() > MAX_NAME) {
                throw new ValidationException("details", "too-long", "The name is too long.");
            }
        }
    }

    private static PageRequest pageable(int page, int size) {
        return PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    private static PageResponse<DataPrincipalRequestView> toPage(Page<DataPrincipalRequest> page,
                                                                  PageRequest pageable) {
        return PageResponse.of(page.getContent().stream().map(r -> toView(r, null, null)).toList(),
                pageable.getPageNumber(), pageable.getPageSize(), page.getTotalElements());
    }

    private static Map<String, Object> summary(DataPrincipalRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subjectUserId", r.getSubjectUserId().toString());
        m.put("type", r.getType().name());
        m.put("status", r.getStatus().name());
        return m;
    }

    private static DataPrincipalRequestView toView(DataPrincipalRequest r, PersonalDataExport export,
                                                   List<String> retained) {
        return new DataPrincipalRequestView(r.getId(), r.getSubjectUserId(), r.getRequestedByUserId(),
                r.getType(), r.getStatus(), r.getDetails(), r.getResolutionNote(), r.getHandledByUserId(),
                r.getHandledAt(), r.getCreatedAt(), export, retained);
    }
}