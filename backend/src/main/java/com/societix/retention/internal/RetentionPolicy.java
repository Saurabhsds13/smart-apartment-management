package com.societix.retention.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A configurable retention policy row (task 35.1; Req 18.4, 25.5, BR14). A row with a {@code null}
 * {@code society_id} is the <strong>platform default</strong> for its category; a row with a
 * non-null {@code society_id} is a <strong>per-society override</strong>.
 *
 * <p>This is a platform/operational entity, <em>not</em> a {@code TenantOwnedEntity}: it must be
 * able to hold a null-society platform-default row and is read/written only by the privileged
 * retention subsystem, never by resident-facing requests. It is therefore mapped as a plain entity
 * (no {@code societyFilter}, no per-request RLS routing).
 */
@Entity
@Table(name = "retention_policies")
public class RetentionPolicy {

    @Id
    @Column(name = "id", nullable = false, updatable = false, insertable = false)
    private UUID id;

    /** {@code null} for the platform default; a society id for a per-society override. */
    @Column(name = "society_id")
    private UUID societyId;

    @Column(name = "category", nullable = false)
    private String category;

    @Column(name = "retention_days", nullable = false)
    private int retentionDays;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, updatable = false, insertable = false)
    private OffsetDateTime updatedAt;

    protected RetentionPolicy() {
        // for JPA
    }

    /**
     * Test-support constructor (package-private). Production rows are created by the V23 migration
     * (platform defaults) or by an operator configuring an override; the entity otherwise has no
     * public mutators. Used by {@code RetentionServiceTest} to stand up in-memory policy rows.
     */
    RetentionPolicy(UUID societyId, String category, int retentionDays, boolean enabled) {
        this.id = com.societix.common.api.Uuids.v7();
        this.societyId = societyId;
        this.category = category;
        this.retentionDays = retentionDays;
        this.enabled = enabled;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSocietyId() {
        return societyId;
    }

    public String getCategory() {
        return category;
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public boolean isEnabled() {
        return enabled;
    }
}
