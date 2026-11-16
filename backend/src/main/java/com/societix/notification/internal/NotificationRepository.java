package com.societix.notification.internal;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/**
 * Tenant-scoped repository for notifications. Every query names both the society and the recipient,
 * so a user can only ever reach their own notifications (Req 15.2), on top of the Hibernate filter
 * and RLS.
 */
public interface NotificationRepository extends TenantScopedRepository<Notification, UUID> {

    Page<Notification> findBySocietyIdAndRecipientUserId(UUID societyId, UUID recipientUserId, Pageable pageable);

    Page<Notification> findBySocietyIdAndRecipientUserIdAndRead(
            UUID societyId, UUID recipientUserId, boolean read, Pageable pageable);

    Optional<Notification> findBySocietyIdAndIdAndRecipientUserId(UUID societyId, UUID id, UUID recipientUserId);

    long countBySocietyIdAndRecipientUserIdAndReadFalse(UUID societyId, UUID recipientUserId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Notification n set n.read = true, n.readAt = :at "
            + "where n.societyId = :societyId and n.recipientUserId = :userId and n.read = false")
    int markAllRead(@Param("societyId") UUID societyId, @Param("userId") UUID userId, @Param("at") OffsetDateTime at);

    /**
     * Retention purge (task 35.1; Req 18.4, 25.5): permanently deletes this Society's notifications
     * created strictly before {@code cutoff}, returning the number removed. The matching
     * {@code notification_deliveries} rows are removed by the database {@code ON DELETE CASCADE}
     * foreign key (V12). The society is named explicitly as defence in depth on top of the armed RLS
     * GUC, so no other society's rows can be reached (Req 1.10).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Notification n where n.societyId = :societyId and n.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("societyId") UUID societyId, @Param("cutoff") OffsetDateTime cutoff);
}
