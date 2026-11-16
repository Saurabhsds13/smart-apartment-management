package com.societix.notification.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.societix.common.api.DeliveryResult;
import com.societix.common.api.Uuids;
import com.societix.notification.api.ChannelType;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One external-channel delivery attempt for a notification (task 18.1; Req 15.3-15.5, BR7).
 * Write-once and tenant-owned. Status values: {@code sent}, {@code failed}, {@code not_configured}.
 */
@Entity
@Table(name = "notification_deliveries")
public class NotificationDelivery extends TenantOwnedEntity {

    static final String SENT = "sent";
    static final String FAILED = "failed";
    static final String NOT_CONFIGURED = "not_configured";

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "notification_id", nullable = false, updatable = false)
    private UUID notificationId;

    @Column(name = "channel", nullable = false, updatable = false)
    private String channel;

    @Column(name = "status", nullable = false, updatable = false)
    private String status;

    @Column(name = "detail", updatable = false)
    private String detail;

    @Column(name = "attempted_at", nullable = false, updatable = false)
    private OffsetDateTime attemptedAt;

    protected NotificationDelivery() {
    }

    NotificationDelivery(UUID societyId, UUID notificationId, ChannelType channel, String status, String detail,
                         OffsetDateTime attemptedAt) {
        super(societyId);
        this.id = Uuids.v7();
        this.notificationId = notificationId;
        this.channel = channel.dbValue();
        this.status = status;
        this.detail = detail;
        this.attemptedAt = attemptedAt;
    }

    /** Maps a channel outcome to the stored status; anything not positively SENT is not claimed. */
    static String statusOf(DeliveryResult result) {
        if (result == DeliveryResult.SENT) {
            return SENT;
        }
        if (result == DeliveryResult.NOT_CONFIGURED) {
            return NOT_CONFIGURED;
        }
        return FAILED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getNotificationId() {
        return notificationId;
    }

    public String getChannel() {
        return channel;
    }

    public String getStatus() {
        return status;
    }

    public String getDetail() {
        return detail;
    }

    public OffsetDateTime getAttemptedAt() {
        return attemptedAt;
    }
}
