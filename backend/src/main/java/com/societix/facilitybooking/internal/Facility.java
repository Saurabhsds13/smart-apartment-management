package com.societix.facilitybooking.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.societix.common.api.Uuids;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * A bookable facility of a Society (task 29.1; Req 12.1, RD7). The configuration is replaced as a
 * whole by {@link #reconfigure}; facilities are deactivated, never deleted, so booking history
 * stays attached. {@code bookableWindow} holds the JSON written by {@link BookableWindowCodec}.
 */
@Entity
@Table(name = "facilities")
public class Facility extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Convert(converter = ApprovalPolicyConverter.class)
    @Column(name = "approval_policy", nullable = false)
    private ApprovalPolicy approvalPolicy;

    @Column(name = "capacity", nullable = false)
    private int capacity;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "bookable_window", nullable = false)
    private String bookableWindow;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Facility() {
    }

    Facility(UUID societyId, String name, ApprovalPolicy approvalPolicy, int capacity, String bookableWindowJson) {
        super(societyId);
        this.id = Uuids.v7();
        this.name = name;
        this.approvalPolicy = approvalPolicy;
        this.capacity = capacity;
        this.bookableWindow = bookableWindowJson;
        this.active = true;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void reconfigure(String newName, ApprovalPolicy newPolicy, int newCapacity, String newWindowJson,
                     boolean newActive) {
        this.name = newName;
        this.approvalPolicy = newPolicy;
        this.capacity = newCapacity;
        this.bookableWindow = newWindowJson;
        this.active = newActive;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public ApprovalPolicy getApprovalPolicy() {
        return approvalPolicy;
    }

    public int getCapacity() {
        return capacity;
    }

    public String getBookableWindow() {
        return bookableWindow;
    }

    public boolean isActive() {
        return active;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
