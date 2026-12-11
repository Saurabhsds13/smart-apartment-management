package com.societix.onboarding.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** One committed import, for the history list. */
public record ImportBatchView(
        UUID id,
        ImportKind kind,
        int totalRows,
        int createdBuildings,
        int createdRecords,
        UUID importedByUserId,
        OffsetDateTime createdAt) {
}