package com.societix.notification.internal;

import java.util.List;
import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for external-channel delivery records (Req 15.5). */
public interface NotificationDeliveryRepository extends TenantScopedRepository<NotificationDelivery, UUID> {

    List<NotificationDelivery> findBySocietyIdAndNotificationId(UUID societyId, UUID notificationId);
}
