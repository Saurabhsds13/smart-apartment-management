package com.societix.notification.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * An in-application notification addressed to one user in one Society (task 18.1; Req 15.1, 15.2).
 * Tenant-owned. The persisted row is the in-app delivery; only the read state ever changes.
 */
@Entity
@Table(name = "notifications")
public class Notification extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "recipient_user_id", nullable = false, updatable = false)
    private UUID recipientUserId;

    @Column(name = "type", nullable = false, updatable = false)
    private String type;

    /** Compact JSON object: {@code {"title":..,"body":..,"data":{..}}}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, updatable = false)
    private String payload;

    @Column(name = "read", nullable = false)
    private boolean read;

    @Column(name = "read_at")
    private OffsetDateTime readAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Notification() {
    }

    Notification(UUID societyId, UUID recipientUserId, String type, String payloadJson, OffsetDateTime createdAt) {
        super(societyId);
        this.id = Uuids.v7();
        this.recipientUserId = recipientUserId;
        this.type = type;
        this.payload = payloadJson;
        this.read = false;
        this.createdAt = createdAt;
    }

    /** Marks the notification read; a no-op if it already is (keeps the first read time). */
    boolean markRead(OffsetDateTime at) {
        if (read) {
            return false;
        }
        this.read = true;
        this.readAt = at;
        return true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRecipientUserId() {
        return recipientUserId;
    }

    public String getType() {
        return type;
    }

    public String getPayload() {
        return payload;
    }

    public boolean isRead() {
        return read;
    }

    public OffsetDateTime getReadAt() {
        return readAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
