package com.societix.maintenance.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A file attached to a maintenance request (task 42.1). The file itself belongs to the
 * filestorage module and is referenced by id only.
 */
@Entity
@Table(name = "maintenance_attachments")
public class MaintenanceAttachment extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "request_id", nullable = false, updatable = false)
    private UUID requestId;

    @Column(name = "file_id", nullable = false, updatable = false)
    private UUID fileId;

    @Column(name = "added_by", nullable = false, updatable = false)
    private UUID addedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected MaintenanceAttachment() {
        // for JPA
    }

    MaintenanceAttachment(UUID societyId, UUID requestId, UUID fileId, UUID addedBy, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.requestId = requestId;
        this.fileId = fileId;
        this.addedBy = addedBy;
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRequestId() {
        return requestId;
    }

    public UUID getFileId() {
        return fileId;
    }

    public UUID getAddedBy() {
        return addedBy;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
