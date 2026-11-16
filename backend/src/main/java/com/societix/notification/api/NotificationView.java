package com.societix.notification.api;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * A notification as shown to its recipient (task 18.1; Req 15.2). Carries the read/unread state.
 * Contains no recipient or society id: the list is always the signed-in user's own notifications.
 */
public record NotificationView(
        UUID id,
        String type,
        String title,
        String body,
        Map<String, String> data,
        boolean read,
        OffsetDateTime createdAt,
        OffsetDateTime readAt) {
}
