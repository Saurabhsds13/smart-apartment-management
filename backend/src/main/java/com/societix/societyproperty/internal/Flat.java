package com.societix.societyproperty.internal;

import java.math.BigDecimal;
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

/**
 * A flat (unit) within a building. Tenant-owned (Req 1.1, 4.3). The owning building is held by id
 * and is fixed at creation; the database composite FK guarantees it belongs to the same Society.
 */
@Entity
@Table(name = "flats")
public class Flat extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "building_id", nullable = false, updatable = false)
    private UUID buildingId;

    @Column(name = "identifier", nullable = false)
    private String identifier;

    @Column(name = "floor")
    private Integer floor;

    @Column(name = "area_sq_ft", precision = 10, scale = 2)
    private BigDecimal areaSqFt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Flat() {
    }

    Flat(UUID societyId, UUID buildingId, String identifier, Integer floor, BigDecimal areaSqFt) {
        super(societyId);
        this.id = Uuids.v7();
        this.buildingId = buildingId;
        this.identifier = identifier;
        this.floor = floor;
        this.areaSqFt = areaSqFt;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void update(String newIdentifier, Integer newFloor, BigDecimal newArea) {
        this.identifier = newIdentifier;
        this.floor = newFloor;
        this.areaSqFt = newArea;
    }

    public UUID getId() {
        return id;
    }

    public UUID getBuildingId() {
        return buildingId;
    }

    public String getIdentifier() {
        return identifier;
    }

    public Integer getFloor() {
        return floor;
    }

    public BigDecimal getAreaSqFt() {
        return areaSqFt;
    }
}
