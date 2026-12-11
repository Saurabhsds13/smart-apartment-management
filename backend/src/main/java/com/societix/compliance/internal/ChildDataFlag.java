package com.societix.compliance.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.compliance.api.ChildDataHandling;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** Marks a Data_Principal as a child with the configured handling (task 36.2; Req 25.8). */
@Entity
@Table(name = "children_data_flags")
public class ChildDataFlag extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "subject_user_id", nullable = false, updatable = false)
    private UUID subjectUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "handling", nullable = false)
    private ChildDataHandling handling;

    @Column(name = "flagged_by_user_id", nullable = false)
    private UUID flaggedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected ChildDataFlag() {
    }

    ChildDataFlag(UUID societyId, UUID subjectUserId, ChildDataHandling handling,
                  UUID flaggedByUserId, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.subjectUserId = subjectUserId;
        this.handling = handling;
        this.flaggedByUserId = flaggedByUserId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void reconfigure(ChildDataHandling handling, UUID flaggedByUserId) {
        this.handling = handling;
        this.flaggedByUserId = flaggedByUserId;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSubjectUserId() {
        return subjectUserId;
    }

    public ChildDataHandling getHandling() {
        return handling;
    }

    public UUID getFlaggedByUserId() {
        return flaggedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}