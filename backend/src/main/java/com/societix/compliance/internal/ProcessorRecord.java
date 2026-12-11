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

/**
 * A processor/vendor relationship involving personal data (task 36.2; Req 25.7). Platform-level
 * like {@link BreachRecord}: a null {@code society_id} is a platform-level processor.
 */
@Entity
@Table(name = "processor_records")
public class ProcessorRecord {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "society_id", updatable = false)
    private UUID societyId;

    @Column(name = "vendor", nullable = false, updatable = false)
    private String vendor;

    @Column(name = "purpose", nullable = false, updatable = false)
    private String purpose;

    @Column(name = "recorded_by_user_id", nullable = false, updatable = false)
    private UUID recordedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected ProcessorRecord() {
    }

    ProcessorRecord(UUID societyId, String vendor, String purpose, UUID recordedByUserId,
                    OffsetDateTime now) {
        this.id = Uuids.v7();
        this.societyId = societyId;
        this.vendor = vendor;
        this.purpose = purpose;
        this.recordedByUserId = recordedByUserId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getId() {
        return id;
    }

    public UUID getSocietyId() {
        return societyId;
    }

    public String getVendor() {
        return vendor;
    }

    public String getPurpose() {
        return purpose;
    }

    public UUID getRecordedByUserId() {
        return recordedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}