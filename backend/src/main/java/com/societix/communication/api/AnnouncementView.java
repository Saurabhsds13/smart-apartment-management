package com.societix.communication.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A published announcement of the current Society, as exposed over the API (Req 6.1).
 *
 * @param targetId the targeted building/flat id, or {@code null} for a society-wide announcement
 */
public record AnnouncementView(
        UUID id,
        String title,
        String body,
        AnnouncementTargetType targetType,
        UUID targetId,
        UUID publishedByUserId,
        OffsetDateTime publishedAt) {
}
