package com.societix.privacy.internal;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;

/** Writes privacy audit entries. Summaries carry codes and ids only, never names or emails. */
@Component
class PrivacyAuditSupport {

    private final AuditService audit;
    private final ObjectMapper objectMapper;

    PrivacyAuditSupport(AuditService audit, ObjectMapper objectMapper) {
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    void record(UUID societyId, UUID actorUserId, String action, String targetType, UUID targetId,
                Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actorUserId)
                .action(action)
                .targetType(targetType)
                .targetId(targetId == null ? null : targetId.toString())
                .beforeSummary(before == null ? null : json(before))
                .afterSummary(after == null ? null : json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}