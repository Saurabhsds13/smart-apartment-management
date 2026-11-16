package com.societix.notification.api;

import java.util.Map;
import java.util.Objects;

/**
 * Content of a notification (task 18.1; Req 15.1).
 *
 * @param type  stable machine-readable event code, e.g. {@code ANNOUNCEMENT_PUBLISHED} (1-100 chars)
 * @param title short human-readable title (1-200 chars)
 * @param body  optional longer text (at most 2000 chars)
 * @param data  optional small key/value references for the client (e.g. {@code announcementId});
 *              summary data only, never secrets or full personal data
 */
public record NotificationPayload(String type, String title, String body, Map<String, String> data) {

    public static final int MAX_TYPE = 100;
    public static final int MAX_TITLE = 200;
    public static final int MAX_BODY = 2000;

    public NotificationPayload {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(title, "title");
        data = data == null ? Map.of() : Map.copyOf(data);
    }

    public static NotificationPayload of(String type, String title, String body) {
        return new NotificationPayload(type, title, body, Map.of());
    }
}
