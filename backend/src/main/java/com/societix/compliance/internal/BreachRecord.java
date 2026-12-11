package com.societix.compliance.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A personal-data breach record (task 36.2; Req 25.6). A platform-level entity like
 * {@code RetentionPolicy}: a null {@code society_id} is a platform-wide breach, so it is not a
 * {@code TenantOwnedEntity}; the service names the society in every query.
 */
@Entity
@Table(name = "breach_records")
public class BreachRecord {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "society_id", updatable = false)
    private UUID societyId;

    @Column(name = "detected_at", nullable = false, updatable = false)
    private OffsetDateTime detectedAt;

    @Column(name = "summary", nullable = false, updatable = false)
    private String summary;

    @Column(name = "notified_at")
    private OffsetDateTime notifiedAt;

    @Column(name = "recorded_by_user_id", nullable = false, updatable = false)
    private UUID recordedByUserId;

    @Column(name = "notified_by_user_id")
    private UUID notifiedByUserId;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected BreachRecord() {
    }

    BreachRecord(UUID societyId, OffsetDateTime detectedAt, String summary,
                 UUID recordedByUserId, OffsetDateTime now) {
        this.id = Uuids.v7();
        this.societyId = societyId;
        this.detectedAt = detectedAt;
        this.summary = summary;
        this.recordedByUserId = recordedByUserId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    boolean isNotified() {
        return notifiedAt != null;
    }

    void markNotified(UUID by, OffsetDateTime when) {
        this.notifiedAt = when.isBefore(detectedAt) ? detectedAt : when;
        this.notifiedByUserId = by;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSocietyId() {
        return societyId;
    }

    public OffsetDateTime getDetectedAt() {
        return detectedAt;
    }

    public String getSummary() {
        return summary;
    }

    public OffsetDateTime getNotifiedAt() {
        return notifiedAt;
    }

    public UUID getRecordedByUserId() {
        return recordedByUserId;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}