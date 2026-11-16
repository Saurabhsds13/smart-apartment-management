package com.societix.visitor.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;
import com.societix.visitor.api.VisitDecision;
import com.societix.visitor.api.VisitorStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A visit to a Society's premises (task 27.1; Req 10.1-10.5). Created INSIDE by recording an
 * entry; the visitor's name, contact, flat, entry time, and entry actor are fixed at creation. The
 * only state change in this task is {@link #recordExit}, which requires the record to be INSIDE,
 * so an exit can never exist without its entry. The decision fields are set once by
 * {@link #recordDecision} (task 27.2; Req 11.2, 11.3). Optimistically locked via {@code version}.
 */
@Entity
@Table(name = "visitor_records")
public class VisitorRecord extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", updatable = false)
    private UUID flatId;

    @Column(name = "visitor_name", nullable = false, updatable = false)
    private String visitorName;

    @Column(name = "contact", updatable = false)
    private String contact;

    @Convert(converter = VisitorStatusConverter.class)
    @Column(name = "status", nullable = false)
    private VisitorStatus status;

    @Column(name = "entry_at", nullable = false, updatable = false)
    private OffsetDateTime entryAt;

    @Column(name = "entry_recorded_by_user_id", nullable = false, updatable = false)
    private UUID entryRecordedByUserId;

    @Column(name = "exit_at")
    private OffsetDateTime exitAt;

    @Column(name = "exit_recorded_by_user_id")
    private UUID exitRecordedByUserId;

    @Convert(converter = VisitDecisionConverter.class)
    @Column(name = "decision")
    private VisitDecision decision;

    @Column(name = "decision_at")
    private OffsetDateTime decisionAt;

    @Column(name = "decided_by_user_id")
    private UUID decidedByUserId;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected VisitorRecord() {
    }

    /** A new INSIDE record; {@code visitorName}/{@code contact} must already be validated and trimmed. */
    VisitorRecord(UUID societyId, UUID flatId, String visitorName, String contact,
                  UUID entryRecordedByUserId, OffsetDateTime entryAt) {
        super(societyId);
        if (visitorName == null || visitorName.isBlank() || entryRecordedByUserId == null || entryAt == null) {
            throw new IllegalArgumentException("An entry needs a visitor name, a recording actor, and a time");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.visitorName = visitorName;
        this.contact = contact;
        this.status = VisitorStatus.INSIDE;
        this.entryAt = entryAt;
        this.entryRecordedByUserId = entryRecordedByUserId;
        this.createdAt = entryAt;
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    boolean isInside() {
        return status == VisitorStatus.INSIDE;
    }

    /**
     * Marks the visitor as exited at the server time {@code when} (Req 10.4). Only an INSIDE
     * record can exit; the exit time never precedes the entry time.
     */
    void recordExit(UUID recordedByUserId, OffsetDateTime when) {
        if (!isInside()) {
            throw new IllegalStateException("Only a visitor who is inside can exit");
        }
        if (recordedByUserId == null || when == null) {
            throw new IllegalArgumentException("An exit needs a recording actor and a time");
        }
        this.status = VisitorStatus.EXITED;
        this.exitAt = when.isBefore(entryAt) ? entryAt : when;
        this.exitRecordedByUserId = recordedByUserId;
    }

    boolean hasDecision() {
        return decision != null;
    }

    /**
     * Records the resident's decision at the server time {@code when} (Req 11.2). A decision is
     * final: a record that already has one cannot be decided again (Req 11.3). The decision time
     * never precedes the entry time.
     */
    void recordDecision(VisitDecision value, UUID decidedBy, OffsetDateTime when) {
        if (hasDecision()) {
            throw new IllegalStateException("A decision is already recorded for this visit");
        }
        if (value == null || decidedBy == null || when == null) {
            throw new IllegalArgumentException("A decision needs a value, a deciding actor, and a time");
        }
        this.decision = value;
        this.decisionAt = when.isBefore(entryAt) ? entryAt : when;
        this.decidedByUserId = decidedBy;
    }

    public UUID getId() {
        return id;
    }

    public UUID getFlatId() {
        return flatId;
    }

    public String getVisitorName() {
        return visitorName;
    }

    public String getContact() {
        return contact;
    }

    public VisitorStatus getStatus() {
        return status;
    }

    public OffsetDateTime getEntryAt() {
        return entryAt;
    }

    public UUID getEntryRecordedByUserId() {
        return entryRecordedByUserId;
    }

    public OffsetDateTime getExitAt() {
        return exitAt;
    }

    public UUID getExitRecordedByUserId() {
        return exitRecordedByUserId;
    }

    public VisitDecision getDecision() {
        return decision;
    }

    public OffsetDateTime getDecisionAt() {
        return decisionAt;
    }

    public UUID getDecidedByUserId() {
        return decidedByUserId;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
