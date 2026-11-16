package com.societix.notification.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Service-provider interface through which the retention subsystem (task 35.1; Req 18.4, 25.5,
 * BR14) asks the notification module to purge expired notifications of one Society.
 *
 * <p><b>Why an SPI (module boundaries):</b> the retention module orchestrates category-specific
 * retention but must not reach into another module's tables. {@code notifications} and
 * {@code notification_deliveries} are owned by the notification module, so it exposes this
 * tenant-scoped purge, mirroring the {@link com.societix.billing.api.PaidAmountProvider} pattern.
 * The retention job arms the single-society tenant scope (Hibernate filter + RLS GUC) for
 * {@code societyId} before calling, so only that Society's rows can be reached (Req 1.10).
 *
 * <p><b>Scope of deletion:</b> notifications created before the cutoff are removed; each
 * notification's external-delivery rows are removed with it (the {@code notification_deliveries}
 * foreign key cascades on delete). Notifications are operational records and carry no financial,
 * audit, or legal-hold integrity, so none are preserved by this operation.
 */
public interface NotificationRetention {

    /**
     * Permanently removes this Society's notifications created strictly before {@code cutoff} (and
     * their delivery rows, which cascade), returning how many notifications were removed.
     *
     * @param societyId the single owning Society whose notifications are being purged (never
     *     {@code null})
     * @param cutoff    the retention cutoff; notifications created before this instant are expired
     * @return the number of notifications removed
     */
    int purgeNotificationsCreatedBefore(UUID societyId, OffsetDateTime cutoff);
}
