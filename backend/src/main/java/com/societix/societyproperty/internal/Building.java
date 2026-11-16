package com.societix.societyproperty.internal;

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

/** A building (wing/block) of a Society. Tenant-owned (Req 1.1, 4.2). */
@Entity
@Table(name = "buildings")
public class Building extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "wing")
    private String wing;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Building() {
    }

    Building(UUID societyId, String name, String wing) {
        super(societyId);
        this.id = Uuids.v7();
        this.name = name;
        this.wing = wing;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void rename(String newName, String newWing) {
        this.name = newName;
        this.wing = newWing;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getWing() {
        return wing;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
