package com.societix.compliance.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ValidationException;
import com.societix.compliance.api.ProcessorRecordView;
import com.societix.compliance.api.ProcessorService;
import com.societix.compliance.internal.ComplianceScope.Resolved;

/** Default {@link ProcessorService} (task 36.2; Req 25.7). Audit entries commit with each change. */
@Service
class ProcessorServiceImpl implements ProcessorService {

    static final int MAX_VENDOR = 200;
    static final int MAX_PURPOSE = 1000;
    static final String RECORDED = "PROCESSOR_RECORDED";

    private final ProcessorRecordRepository processors;
    private final ComplianceScope scope;
    private final AuditService audit;
    private final Clock clock;

    ProcessorServiceImpl(ProcessorRecordRepository processors, ComplianceScope scope,
                         AuditService audit, Clock clock) {
        this.processors = processors;
        this.scope = scope;
        this.audit = audit;
        this.clock = clock;
    }

    @Override
    @Transactional
    public ProcessorRecordView record(UUID societyId, String vendor, String purpose) {
        Resolved resolved = scope.forWrite(societyId);
        String v = vendor == null ? "" : vendor.strip();
        String p = purpose == null ? "" : purpose.strip();
        List<ApiFieldError> errors = new java.util.ArrayList<>();
        if (v.isEmpty()) {
            errors.add(new ApiFieldError("vendor", "required", "Enter the vendor name."));
        } else if (v.length() > MAX_VENDOR) {
            errors.add(new ApiFieldError("vendor", "too-long", "Use at most " + MAX_VENDOR + " characters."));
        }
        if (p.isEmpty()) {
            errors.add(new ApiFieldError("purpose", "required", "Enter the processing purpose."));
        } else if (p.length() > MAX_PURPOSE) {
            errors.add(new ApiFieldError("purpose", "too-long", "Use at most " + MAX_PURPOSE + " characters."));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The processor record is invalid.", errors);
        }
        ProcessorRecord saved = processors.saveAndFlush(new ProcessorRecord(
                resolved.societyId(), v, p, resolved.actor().userId(), OffsetDateTime.now(clock)));
        audit.record(AuditEntry.builder()
                .societyId(resolved.societyId())
                .actorUserId(resolved.actor().userId())
                .action(RECORDED)
                .targetType("ProcessorRecord")
                .targetId(saved.getId().toString())
                .build());
        return toView(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProcessorRecordView> list() {
        Resolved resolved = scope.forRead();
        List<ProcessorRecord> rows = resolved.societyId() == null
                ? processors.findAllNewestFirst()
                : processors.findOfSociety(resolved.societyId());
        return rows.stream().map(ProcessorServiceImpl::toView).toList();
    }

    static ProcessorRecordView toView(ProcessorRecord r) {
        return new ProcessorRecordView(r.getId(), r.getSocietyId(), r.getVendor(), r.getPurpose(),
                r.getCreatedAt());
    }
}