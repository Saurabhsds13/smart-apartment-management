package com.societix.privacy.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.privacy.api.RequestStatus;
import com.societix.privacy.api.RequestType;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** An access, correction, or erasure request about one data principal (task 36.1; Req 25.3). */
@Entity
@Table(name = "data_principal_requests")
public class DataPrincipalRequest extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "subject_user_id", nullable = false, updatable = false)
    private UUID subjectUserId;

    @Column(name = "requested_by_user_id", nullable = false, updatable = false)
    private UUID requestedByUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "request_type", nullable = false, updatable = false)
    private RequestType type;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private RequestStatus status;

    @Column(name = "details")
    private String details;

    @Column(name = "resolution_note")
    private String resolutionNote;

    @Column(name = "handled_by_user_id")
    private UUID handledByUserId;

    @Column(name = "handled_at")
    private OffsetDateTime handledAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected DataPrincipalRequest() {
    }

    DataPrincipalRequest(UUID societyId, UUID subjectUserId, UUID requestedByUserId, RequestType type,
                         String details, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.subjectUserId = subjectUserId;
        this.requestedByUserId = requestedByUserId;
        this.type = type;
        this.status = RequestStatus.submitted;
        this.details = details;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void resolve(RequestStatus outcome, String note, UUID handler, OffsetDateTime now) {
        this.status = outcome;
        this.resolutionNote = note;
        this.handledByUserId = handler;
        this.handledAt = now;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSubjectUserId() {
        return subjectUserId;
    }

    public UUID getRequestedByUserId() {
        return requestedByUserId;
    }

    public RequestType getType() {
        return type;
    }

    public RequestStatus getStatus() {
        return status;
    }

    public String getDetails() {
        return details;
    }

    public String getResolutionNote() {
        return resolutionNote;
    }

    public UUID getHandledByUserId() {
        return handledByUserId;
    }

    public OffsetDateTime getHandledAt() {
        return handledAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}