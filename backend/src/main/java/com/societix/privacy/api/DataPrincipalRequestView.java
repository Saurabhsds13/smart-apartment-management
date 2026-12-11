package com.societix.privacy.api;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * A data-principal request and how it was handled. {@code export} is set only on the response that
 * fulfils an access request and is never stored. {@code retained} names the record categories kept
 * after an erasure for financial and audit integrity (Req 18.6, 25.3).
 */
public record DataPrincipalRequestView(
        UUID id,
        UUID subjectUserId,
        UUID requestedByUserId,
        RequestType type,
        RequestStatus status,
        String details,
        String resolutionNote,
        UUID handledByUserId,
        OffsetDateTime handledAt,
        OffsetDateTime createdAt,
        PersonalDataExport export,
        List<String> retained) {
}