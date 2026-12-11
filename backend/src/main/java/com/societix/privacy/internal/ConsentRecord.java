package com.societix.privacy.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.privacy.api.LawfulGround;
import com.societix.privacy.api.ProcessingPurpose;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** Consent or lawful-ground record of one member for one purpose (task 36.1; Req 25.1, 25.2). */
@Entity
@Table(name = "consent_records")
public class ConsentRecord extends TenantOwnedEntity {

    static final String GRANTED = "granted";
    static final String WITHDRAWN = "withdrawn";

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false)
    private ProcessingPurpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(name = "lawful_ground", nullable = false)
    private LawfulGround lawfulGround;

    @Column(name = "notice_version", nullable = false)
    private String noticeVersion;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "granted_at", nullable = false)
    private OffsetDateTime grantedAt;

    @Column(name = "withdrawn_at")
    private OffsetDateTime withdrawnAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected ConsentRecord() {
    }

    ConsentRecord(UUID societyId, UUID userId, ProcessingPurpose purpose, LawfulGround ground,
                  String noticeVersion, OffsetDateTime now) {
        super(societyId);
        this.id = Uuids.v7();
        this.userId = userId;
        this.purpose = purpose;
        this.lawfulGround = ground;
        this.noticeVersion = noticeVersion;
        this.status = GRANTED;
        this.grantedAt = now;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    void grantAgain(LawfulGround ground, String noticeVersion, OffsetDateTime now) {
        this.lawfulGround = ground;
        this.noticeVersion = noticeVersion;
        this.status = GRANTED;
        this.grantedAt = now;
        this.withdrawnAt = null;
    }

    void withdraw(OffsetDateTime now) {
        this.status = WITHDRAWN;
        this.withdrawnAt = now;
    }

    boolean isGranted() {
        return GRANTED.equals(status);
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public ProcessingPurpose getPurpose() {
        return purpose;
    }

    public LawfulGround getLawfulGround() {
        return lawfulGround;
    }

    public String getNoticeVersion() {
        return noticeVersion;
    }

    public OffsetDateTime getGrantedAt() {
        return grantedAt;
    }

    public OffsetDateTime getWithdrawnAt() {
        return withdrawnAt;
    }
}