package com.societix.visitor.internal;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.visitor.api.VisitorRetention;

/**
 * Visitor module's implementation of the {@link VisitorRetention} SPI (task 35.1; Req 18.4, 25.5,
 * BR14). Deletes only the Society's EXITED visitor records older than the cutoff; visitors still
 * inside are preserved.
 *
 * <p>The retention job arms the single-society tenant scope (Hibernate filter + RLS GUC) for
 * {@code societyId} and runs this call inside that transaction, so the delete is confined to that
 * one Society; the {@code societyId} is additionally bound into the delete predicate as defence in
 * depth (Req 1.10). This is a read-model-style maintenance operation that performs no user-facing
 * permission check — the privileged retention subsystem is the only caller.
 */
@Service
class VisitorRetentionImpl implements VisitorRetention {

    private final VisitorRecordRepository records;

    VisitorRetentionImpl(VisitorRecordRepository records) {
        this.records = records;
    }

    @Override
    @Transactional
    public int purgeExitedVisitorsEnteredBefore(UUID societyId, OffsetDateTime cutoff) {
        Objects.requireNonNull(societyId, "societyId must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        return records.deleteExitedEnteredBefore(societyId, cutoff);
    }
}
