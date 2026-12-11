package com.societix.onboarding.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.onboarding.api.ImportKind;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A committed CSV import (task 39.2). Tenant-owned; immutable once written. */
@Entity
@Table(name = "import_batches")
public class ImportBatch extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private ImportKind kind;

    @Column(name = "total_rows", nullable = false, updatable = false)
    private int totalRows;

    @Column(name = "created_buildings", nullable = false, updatable = false)
    private int createdBuildings;

    @Column(name = "created_records", nullable = false, updatable = false)
    private int createdRecords;

    @Column(name = "imported_by_user_id", nullable = false, updatable = false)
    private UUID importedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected ImportBatch() {
    }

    ImportBatch(UUID societyId, ImportKind kind, int totalRows, int createdBuildings, int createdRecords,
                UUID importedByUserId, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.kind = kind;
        this.totalRows = totalRows;
        this.createdBuildings = createdBuildings;
        this.createdRecords = createdRecords;
        this.importedByUserId = importedByUserId;
        this.createdAt = now;
    }

    public UUID getId() {
        return id;
    }

    public ImportKind getKind() {
        return kind;
    }

    public int getTotalRows() {
        return totalRows;
    }

    public int getCreatedBuildings() {
        return createdBuildings;
    }

    public int getCreatedRecords() {
        return createdRecords;
    }

    public UUID getImportedByUserId() {
        return importedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}