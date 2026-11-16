package com.societix.resident.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.resident.api.ResidentRelation;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * A user's association with a flat as owner, tenant, or family member (task 16.1; Req 5.1-5.7).
 * Active while {@code endAt} is null. Ending stamps {@code endAt}; the row is never deleted
 * (Req 5.5, BR8). Flat, user, relation, start, and parent are fixed at creation.
 */
@Entity
@Table(name = "resident_associations")
public class ResidentAssociation extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Convert(converter = ResidentRelationConverter.class)
    @Column(name = "relation", nullable = false, updatable = false)
    private ResidentRelation relation;

    @Column(name = "start_at", nullable = false, updatable = false)
    private OffsetDateTime startAt;

    @Column(name = "end_at")
    private OffsetDateTime endAt;

    @Column(name = "parent_association_id", updatable = false)
    private UUID parentAssociationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected ResidentAssociation() {
    }

    ResidentAssociation(UUID societyId, UUID flatId, UUID userId, ResidentRelation relation,
                        UUID parentAssociationId, OffsetDateTime startAt) {
        super(societyId);
        if ((relation == ResidentRelation.FAMILY) != (parentAssociationId != null)) {
            throw new IllegalArgumentException("A family association needs a parent; owners and tenants have none");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.userId = userId;
        this.relation = relation;
        this.parentAssociationId = parentAssociationId;
        this.startAt = startAt;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    /** Ends the association at {@code when} (never before it started). No-op guard is the caller's. */
    void end(OffsetDateTime when) {
        if (endAt != null) {
            throw new IllegalStateException("Association already ended");
        }
        this.endAt = when.isBefore(startAt) ? startAt : when;
    }

    boolean isActive() {
        return endAt == null;
    }

    boolean isHousehold() {
        return relation == ResidentRelation.OWNER || relation == ResidentRelation.TENANT;
    }

    public UUID getId() {
        return id;
    }

    public UUID getFlatId() {
        return flatId;
    }

    public UUID getUserId() {
        return userId;
    }

    public ResidentRelation getRelation() {
        return relation;
    }

    public OffsetDateTime getStartAt() {
        return startAt;
    }

    public OffsetDateTime getEndAt() {
        return endAt;
    }

    public UUID getParentAssociationId() {
        return parentAssociationId;
    }
}
