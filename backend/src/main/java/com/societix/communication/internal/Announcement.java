package com.societix.communication.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.communication.api.AnnouncementTargetType;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A published announcement of a Society (task 19.1; Req 6.1-6.7). Immutable once published:
 * there is no edit path, so every column is fixed at creation.
 */
@Entity
@Table(name = "announcements")
public class Announcement extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "title", nullable = false, updatable = false)
    private String title;

    @Column(name = "body", nullable = false, updatable = false)
    private String body;

    @Convert(converter = AnnouncementTargetTypeConverter.class)
    @Column(name = "target_type", nullable = false, updatable = false)
    private AnnouncementTargetType targetType;

    @Column(name = "target_id", updatable = false)
    private UUID targetId;

    @Column(name = "published_by_user_id", updatable = false)
    private UUID publishedByUserId;

    @Column(name = "published_at", nullable = false, updatable = false)
    private OffsetDateTime publishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Announcement() {
    }

    Announcement(UUID societyId, String title, String body, AnnouncementTargetType targetType, UUID targetId,
                 UUID publishedByUserId, OffsetDateTime publishedAt) {
        super(societyId);
        if ((targetType == AnnouncementTargetType.SOCIETY) != (targetId == null)) {
            throw new IllegalArgumentException("Only a society-wide announcement has no target id");
        }
        this.id = Uuids.v7();
        this.title = title;
        this.body = body;
        this.targetType = targetType;
        this.targetId = targetId;
        this.publishedByUserId = publishedByUserId;
        this.publishedAt = publishedAt;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public AnnouncementTargetType getTargetType() {
        return targetType;
    }

    public UUID getTargetId() {
        return targetId;
    }

    public UUID getPublishedByUserId() {
        return publishedByUserId;
    }

    public OffsetDateTime getPublishedAt() {
        return publishedAt;
    }
}
