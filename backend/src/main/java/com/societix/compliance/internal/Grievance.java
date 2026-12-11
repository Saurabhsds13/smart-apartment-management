package com.societix.compliance.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.compliance.api.GrievanceStatus;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** A Data_Principal's grievance (task 36.2; Req 25.4). Tenant-owned. */
@Entity
@Table(name = "grievances")
public class Grievance extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "raised_by_user_id", nullable = false, updatable = false)
    private UUID raisedByUserId;

    @Column(name = "details", nullable = false, updatable = false)
    private String details;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private GrievanceStatus status;

    @Column(name = "resolution_note")
    private String resolutionNote;

    @Column(name = "handled_by_user_id")
    private UUID handledByUserId;

    @Column(name = "handled_at")
    private OffsetDateTime handledAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Grievance() {
    }

    Grievance(UUID societyId, UUID raisedByUserId, String details, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.raisedByUserId = raisedByUserId;
        this.details = details;
        this.status = GrievanceStatus.OPEN;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    /** Moves to {@code next}; the caller has checked {@link GrievanceStatus#canMoveTo}. */
    void moveTo(GrievanceStatus next, String note, UUID handler, OffsetDateTime when) {
        this.status = next;
        this.resolutionNote = note;
        this.handledByUserId = handler;
        this.handledAt = when;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRaisedByUserId() {
        return raisedByUserId;
    }

    public String getDetails() {
        return details;
    }

    public GrievanceStatus getStatus() {
        return status;
    }

    public String getResolutionNote() {
        return resolutionNote;
    }

    public UUID getHandledByUserId() {
        return handledByUserId;
    }

    public OffsetDateTime getHandledAt() {
        return handledAt;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}