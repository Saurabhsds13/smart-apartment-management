package com.societix.onboarding.api;

import java.util.UUID;

/** Outcome of a committed import. */
public record ImportResult(
        UUID batchId, ImportKind kind, int totalRows, int createdBuildings, int createdRecords) {
}