package com.societix.notification.internal;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.notification.api.NotificationRetention;

/**
 * Notification module's implementation of the {@link NotificationRetention} SPI (task 35.1;
 * Req 18.4, 25.5, BR14). Deletes the Society's notifications created before the cutoff; their
 * external-delivery rows cascade away with them (V12 {@code ON DELETE CASCADE}).
 *
 * <p>The retention job arms the single-society tenant scope (Hibernate filter + RLS GUC) for
 * {@code societyId} and runs this call inside that transaction, so the delete is confined to that
 * one Society; the {@code societyId} is additionally bound into the predicate as defence in depth
 * (Req 1.10). Notifications carry no financial/audit/legal-hold integrity, so nothing is preserved.
 */
@Service
class NotificationRetentionImpl implements NotificationRetention {

    private final NotificationRepository notifications;

    NotificationRetentionImpl(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @Override
    @Transactional
    public int purgeNotificationsCreatedBefore(UUID societyId, OffsetDateTime cutoff) {
        Objects.requireNonNull(societyId, "societyId must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        return notifications.deleteCreatedBefore(societyId, cutoff);
    }
}
