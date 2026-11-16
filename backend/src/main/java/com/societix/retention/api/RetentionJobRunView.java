package com.societix.retention.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Read-only view of one recorded retention job execution (task 35.1; Req 20.3, 20.5).
 *
 * @param id           the run id
 * @param societyId    the single Society this run operated on
 * @param category     the data category purged
 * @param status       the terminal (or current) status of the run
 * @param startedAt    when the run moved to {@link RetentionJobStatus#IN_PROGRESS}, or {@code null}
 * @param finishedAt   when the run reached a terminal status, or {@code null}
 * @param removedCount how many rows were removed/anonymized
 * @param error        the captured error on a failed run, otherwise {@code null}
 */
public record RetentionJobRunView(
        UUID id,
        UUID societyId,
        RetentionCategory category,
        RetentionJobStatus status,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        int removedCount,
        String error) {
}
