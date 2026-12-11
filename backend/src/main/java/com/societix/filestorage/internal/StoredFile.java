package com.societix.filestorage.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** Metadata of an uploaded file (task 34.2). The bytes live in the {@link BlobStore}. */
@Entity
@Table(name = "files")
public class StoredFile extends TenantOwnedEntity {

    static final String TEMPORARY = "temporary";
    static final String ATTACHED = "attached";

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "original_name", nullable = false, updatable = false)
    private String originalName;

    @Column(name = "content_type", nullable = false, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "uploaded_by_user_id", nullable = false, updatable = false)
    private UUID uploadedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected StoredFile() {
    }

    StoredFile(UUID id, UUID societyId, String originalName, String contentType, long sizeBytes,
               String storageKey, UUID uploadedByUserId, OffsetDateTime now) {
        super(societyId);
        this.id = id;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.storageKey = storageKey;
        this.status = TEMPORARY;
        this.uploadedByUserId = uploadedByUserId;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** A new file id, so the storage key can be derived before the row is built. */
    static UUID newId() {
        return Uuids.v7();
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void markAttached() {
        this.status = ATTACHED;
    }

    boolean isAttached() {
        return ATTACHED.equals(status);
    }

    public UUID getId() {
        return id;
    }

    public String getOriginalName() {
        return originalName;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public UUID getUploadedByUserId() {
        return uploadedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
