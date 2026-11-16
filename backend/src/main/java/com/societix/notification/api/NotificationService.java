package com.societix.notification.api;

import java.util.Set;
import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * In-application notifications (task 18.1; Req 15.1-15.5, BR7).
 *
 * <p><strong>Creating.</strong> {@link #createInApp} is called in-process by other modules
 * (announcements, maintenance, visitors, ...) inside the transaction that commits the triggering
 * event, so the notification commits with it (Req 15.1). The in-app notification is always
 * delivered; external channels, when requested, are attempted afterwards and their outcome recorded
 * separately. A failed or unconfigured external channel never discards the notification and is
 * never reported as delivered (Req 15.4, 15.5, BR7).
 *
 * <p><strong>Reading.</strong> The list/read operations always act on the signed-in user's own
 * notifications in the current Society (Req 15.2); another user's notification is not-found.
 */
public interface NotificationService {

    /**
     * Creates an in-app notification for {@code recipientUserId} in {@code societyId}, which must be
     * the current, server-derived Tenant_Context.
     *
     * @return the new notification id
     * @throws com.societix.common.api.ValidationException if the payload is invalid
     * @throws IllegalArgumentException if {@code societyId} is not the current Tenant_Context
     */
    UUID createInApp(UUID recipientUserId, UUID societyId, NotificationPayload payload);

    /**
     * As {@link #createInApp(UUID, UUID, NotificationPayload)}, additionally attempting delivery
     * through each requested external channel and recording each outcome (Req 15.3-15.5).
     */
    UUID createInApp(UUID recipientUserId, UUID societyId, NotificationPayload payload,
                     Set<ChannelType> externalChannels);

    /**
     * The signed-in user's notifications in the current Society, newest first.
     *
     * @param read {@code null} for all, {@code false} for unread only, {@code true} for read only
     */
    PageResponse<NotificationView> listMine(Boolean read, int page, int size);

    /** Number of the signed-in user's unread notifications in the current Society. */
    long countMyUnread();

    /**
     * Marks one of the signed-in user's notifications as read (idempotent).
     *
     * @throws com.societix.common.api.NotFoundException if it does not exist or is not the user's
     */
    NotificationView markRead(UUID notificationId);

    /** Marks all of the signed-in user's unread notifications as read; returns how many changed. */
    int markAllRead();
}
