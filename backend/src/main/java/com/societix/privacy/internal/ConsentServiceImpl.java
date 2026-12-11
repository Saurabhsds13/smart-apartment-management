package com.societix.privacy.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.SocietyMemberDirectory;
import com.societix.privacy.api.ConsentService;
import com.societix.privacy.api.ConsentView;
import com.societix.privacy.api.LawfulGround;
import com.societix.privacy.api.PrivacyNotice;
import com.societix.privacy.api.ProcessingPurpose;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link ConsentService} (task 36.1; Req 25.1, 25.2). A member records and withdraws only
 * their own consent; the audit entry is written in the same transaction as the change.
 * LEGAL-REVIEW-PENDING: capability only.
 */
@Service
class ConsentServiceImpl implements ConsentService {

    static final String CONSENT_RECORDED = "CONSENT_RECORDED";
    static final String CONSENT_WITHDRAWN = "CONSENT_WITHDRAWN";

    private final ConsentRecordRepository consents;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final SocietyMemberDirectory members;
    private final PrivacyAuditSupport audit;
    private final Clock clock;

    ConsentServiceImpl(ConsentRecordRepository consents, TenantDataScope tenantDataScope,
                       TenantContext tenantContext, CurrentActor currentActor,
                       AuthorizationService authorization, SocietyMemberDirectory members,
                       PrivacyAuditSupport audit, Clock clock) {
        this.consents = consents;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.members = members;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    public PrivacyNotice notice() {
        return PrivacyNotice.current();
    }

    @Override
    @Transactional
    public ConsentView record(ProcessingPurpose purpose, String noticeVersion) {
        tenantDataScope.activate();
        Actor actor = member();
        UUID societyId = tenantContext.currentSocietyId();
        if (purpose == null) {
            throw new ValidationException("purpose", "required", "A processing purpose is required.");
        }
        if (!PrivacyNotice.CURRENT_VERSION.equals(noticeVersion)) {
            throw new ValidationException("noticeVersion", "outdated",
                    "Review the current privacy notice before continuing.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        LawfulGround ground = purpose.defaultGround();
        ConsentRecord record = consents
                .findBySocietyIdAndUserIdAndPurpose(societyId, actor.userId(), purpose).orElse(null);
        Map<String, Object> before = record == null ? null : summary(record);
        if (record == null) {
            record = new ConsentRecord(societyId, actor.userId(), purpose, ground, noticeVersion, now);
        } else {
            record.grantAgain(ground, noticeVersion, now);
        }
        record = consents.saveAndFlush(record);
        audit.record(societyId, actor.userId(), CONSENT_RECORDED, "ConsentRecord", record.getId(),
                before, summary(record));
        return toView(record);
    }

    @Override
    @Transactional
    public ConsentView withdraw(ProcessingPurpose purpose) {
        tenantDataScope.activate();
        Actor actor = member();
        UUID societyId = tenantContext.currentSocietyId();
        if (purpose == null) {
            throw new ValidationException("purpose", "required", "A processing purpose is required.");
        }
        if (!purpose.consentRequired()) {
            throw new ValidationException("purpose", "not-consent-based",
                    "This purpose does not rest on consent, so there is no consent to withdraw.");
        }
        ConsentRecord record = consents
                .findBySocietyIdAndUserIdAndPurpose(societyId, actor.userId(), purpose)
                .orElseThrow(() -> new NotFoundException("The requested resource was not found."));
        if (record.isGranted()) {
            Map<String, Object> before = summary(record);
            record.withdraw(OffsetDateTime.now(clock));
            record = consents.saveAndFlush(record);
            audit.record(societyId, actor.userId(), CONSENT_WITHDRAWN, "ConsentRecord", record.getId(),
                    before, summary(record));
        }
        return toView(record);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConsentView> listMine() {
        tenantDataScope.activate();
        Actor actor = member();
        return consents.findBySocietyIdAndUserIdOrderByPurpose(
                tenantContext.currentSocietyId(), actor.userId()).stream().map(ConsentServiceImpl::toView).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ConsentView> listFor(UUID userId) {
        tenantDataScope.activate();
        Actor actor = member();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        UUID societyId = tenantContext.currentSocietyId();
        if (userId == null || members.summaries(societyId, List.of(userId)).isEmpty()) {
            throw new NotFoundException("The requested resource was not found.");
        }
        return consents.findBySocietyIdAndUserIdOrderByPurpose(societyId, userId).stream()
                .map(ConsentServiceImpl::toView).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isProcessingPermitted(UUID userId, ProcessingPurpose purpose) {
        if (userId == null || purpose == null) {
            return false;
        }
        if (!purpose.consentRequired()) {
            return true;
        }
        tenantDataScope.activate();
        return consents.findBySocietyIdAndUserIdAndPurpose(tenantContext.currentSocietyId(), userId, purpose)
                .map(ConsentRecord::isGranted).orElse(false);
    }

    private Actor member() {
        Actor actor = currentActor.require();
        if (actor.societyId().isEmpty() || actor.roles().isEmpty()) {
            throw new AuthorizationException();
        }
        return actor;
    }

    private static Map<String, Object> summary(ConsentRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", r.getUserId().toString());
        m.put("purpose", r.getPurpose().name());
        m.put("lawfulGround", r.getLawfulGround().name());
        m.put("noticeVersion", r.getNoticeVersion());
        m.put("granted", r.isGranted());
        return m;
    }

    private static ConsentView toView(ConsentRecord r) {
        return new ConsentView(r.getUserId(), r.getPurpose(), r.getLawfulGround(), r.getNoticeVersion(),
                r.isGranted(), r.getGrantedAt(), r.getWithdrawnAt());
    }
}