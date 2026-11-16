package com.societix.maintenance.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.maintenance.api.MaintenanceStatus;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A maintenance request about a flat or a common area ({@code flatId == null}) (task 20.1;
 * Req 7.1-7.6). Requester, flat, and description are fixed at creation; the status moves only
 * through {@link #assign} and {@link #moveTo}, which enforce the lifecycle in
 * {@link MaintenanceStatus}. Optimistically locked via {@code version}.
 */
@Entity
@Table(name = "maintenance_requests")
public class MaintenanceRequest extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", updatable = false)
    private UUID flatId;

    @Column(name = "requested_by_user_id", nullable = false, updatable = false)
    private UUID requestedByUserId;

    @Column(name = "description", nullable = false, updatable = false)
    private String description;

    @Convert(converter = MaintenanceStatusConverter.class)
    @Column(name = "status", nullable = false)
    private MaintenanceStatus status;

    @Column(name = "assignee_user_id")
    private UUID assigneeUserId;

    @Column(name = "status_updated_at", nullable = false)
    private OffsetDateTime statusUpdatedAt;

    @Column(name = "resolved_at")
    private OffsetDateTime resolvedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected MaintenanceRequest() {
    }

    MaintenanceRequest(UUID societyId, UUID flatId, UUID requestedByUserId, String description,
                       OffsetDateTime createdAt) {
        super(societyId);
        if (requestedByUserId == null || description == null || description.isBlank()) {
            throw new IllegalArgumentException("A request needs a requester and a description");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.requestedByUserId = requestedByUserId;
        this.description = description;
        this.status = MaintenanceStatus.OPEN;
        this.createdAt = createdAt;
        this.statusUpdatedAt = createdAt;
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    /** (Re-)assigns to {@code assignee}; the status becomes ASSIGNED (Req 7.3). */
    void assign(UUID assignee, OffsetDateTime when) {
        if (!status.isAssignable()) {
            throw new IllegalStateException("A resolved request cannot be assigned");
        }
        this.assigneeUserId = assignee;
        this.status = MaintenanceStatus.ASSIGNED;
        this.statusUpdatedAt = when;
    }

    /** Moves to a permitted next status (Req 7.5); resolving stamps the resolution time (Req 7.6). */
    void moveTo(MaintenanceStatus next, OffsetDateTime when) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("Transition " + status + " -> " + next + " is not permitted");
        }
        this.status = next;
        this.statusUpdatedAt = when;
        if (next == MaintenanceStatus.RESOLVED) {
            this.resolvedAt = when.isBefore(createdAt) ? createdAt : when;
        }
    }

    boolean isCommonArea() {
        return flatId == null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getFlatId() {
        return flatId;
    }

    public UUID getRequestedByUserId() {
        return requestedByUserId;
    }

    public String getDescription() {
        return description;
    }

    public MaintenanceStatus getStatus() {
        return status;
    }

    public UUID getAssigneeUserId() {
        return assigneeUserId;
    }

    public OffsetDateTime getStatusUpdatedAt() {
        return statusUpdatedAt;
    }

    public OffsetDateTime getResolvedAt() {
        return resolvedAt;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
