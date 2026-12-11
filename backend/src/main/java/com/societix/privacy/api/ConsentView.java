package com.societix.privacy.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A recorded consent or lawful ground for one purpose. */
public record ConsentView(
        UUID userId,
        ProcessingPurpose purpose,
        LawfulGround lawfulGround,
        String noticeVersion,
        boolean granted,
        OffsetDateTime grantedAt,
        OffsetDateTime withdrawnAt) {
}