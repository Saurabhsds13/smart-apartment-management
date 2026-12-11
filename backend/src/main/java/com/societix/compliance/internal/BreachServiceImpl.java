package com.societix.compliance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.BreachRecordView;
import com.societix.compliance.api.BreachService;
import com.societix.compliance.internal.ComplianceScope.Resolved;

/** Default {@link BreachService} (task 36.2; Req 25.6). Audit entries commit with each change. */
@Service
class BreachServiceImpl implements BreachService {

    static final int MAX_SUMMARY = 2000;
    static final String RECORDED = "BREACH_RECORDED";
    static final String NOTIFIED = "BREACH_NOTIFIED";
    private static final String NOT_FOUND = "The requested resource was not found.";

    private final BreachRecordRepository breaches;
    private final ComplianceScope scope;
    private final AuditService audit;
    private final Clock clock;

    BreachServiceImpl(BreachRecordRepository breaches, ComplianceScope scope,
                      AuditService audit, Clock clock) {
        this.breaches = breaches;
        this.scope = scope;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public BreachRecordView record(UUID societyId, OffsetDateTime detectedAt, String summary) {
        Resolved resolved = scope.forWrite(societyId);
        String text = summary == null ? "" : summary.strip();
        if (text.isEmpty()) {
            throw new ValidationException("summary", "required", "Describe the breach.");
        }
        if (text.length() > MAX_SUMMARY) {
            throw new ValidationException("summary", "too-long", "Use at most " + MAX_SUMMARY + " characters.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (detectedAt == null) {
            throw new ValidationException("detectedAt", "required", "Enter when the breach was detected.");
        }
        if (detectedAt.isAfter(now)) {
            throw new ValidationException("detectedAt", "future", "The detection time cannot be in the future.");
        }
        BreachRecord saved = breaches.saveAndFlush(
                new BreachRecord(resolved.societyId(), detectedAt, text, resolved.actor().userId(), now));
        audit.record(AuditEntry.builder()
                .societyId(resolved.societyId())
                .actorUserId(resolved.actor().userId())
                .action(RECORDED)
                .targetType("BreachRecord")
                .targetId(saved.getId().toString())
                .afterSummary("{\"notified\":false}")
                .build());
        return toView(saved);
    }

    @Override
    @Transactional
    public BreachRecordView markNotified(UUID id) {
        Resolved resolved = scope.forRead();
        BreachRecord breach = id == null ? null : breaches.findById(id).orElse(null);
        if (breach == null || !ComplianceScope.visible(resolved, breach.getSocietyId())) {
            throw new NotFoundException(NOT_FOUND);
        }
        if (breach.isNotified()) {
            throw new ConflictException("Notification of this breach is already recorded.");
        }
        breach.markNotified(resolved.actor().userId(), OffsetDateTime.now(clock));
        try {
            breaches.saveAndFlush(breach);
        } catch (ObjectOptimisticLockingFailureException e) {
            throw new ConflictException("The breach record was changed by someone else. Reload and try again.");
        }
        audit.record(AuditEntry.builder()
                .societyId(breach.getSocietyId())
                .actorUserId(resolved.actor().userId())
                .action(NOTIFIED)
                .targetType("BreachRecord")
                .targetId(id.toString())
                .beforeSummary("{\"notified\":false}")
                .afterSummary("{\"notified\":true}")
                .build());
        return toView(breach);
    }

    @Override
    @Transactional(readOnly = true)
    public List<BreachRecordView> list() {
        Resolved resolved = scope.forRead();
        List<BreachRecord> rows = resolved.societyId() == null
                ? breaches.findAllNewestFirst()
                : breaches.findOfSociety(resolved.societyId());
        return rows.stream().map(BreachServiceImpl::toView).toList();
    }

    static BreachRecordView toView(BreachRecord b) {
        return new BreachRecordView(b.getId(), b.getSocietyId(), b.getDetectedAt(), b.getSummary(),
                b.getNotifiedAt(), b.getCreatedAt());
    }
}