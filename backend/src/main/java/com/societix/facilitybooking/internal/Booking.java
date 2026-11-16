package com.societix.facilitybooking.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.societix.common.api.Uuids;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A booking of a facility for the half-open window {@code [startAt, endAt)} (task 29.2;
 * Req 12.2-12.11). The facility, flat, requester, window, and attendees are fixed at creation;
 * only the status moves, through the guarded transition methods below (each throws
 * {@link IllegalStateException} from a state that does not allow it, so the service checks
 * first and reports a conflict). Optimistically locked via {@code version}.
 */
@Entity
@Table(name = "bookings")
public class Booking extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "facility_id", nullable = false, updatable = false)
    private UUID facilityId;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "requested_by_user_id", nullable = false, updatable = false)
    private UUID requestedByUserId;

    @Column(name = "start_at", nullable = false, updatable = false)
    private OffsetDateTime startAt;

    @Column(name = "end_at", nullable = false, updatable = false)
    private OffsetDateTime endAt;

    @Column(name = "attendees", nullable = false, updatable = false)
    private int attendees;

    @Convert(converter = BookingStatusConverter.class)
    @Column(name = "status", nullable = false)
    private BookingStatus status;

    @Column(name = "decided_by_user_id")
    private UUID decidedByUserId;

    @Column(name = "decided_at")
    private OffsetDateTime decidedAt;

    @Column(name = "cancelled_by_user_id")
    private UUID cancelledByUserId;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    @Column(name = "no_show_recorded_by_user_id")
    private UUID noShowRecordedByUserId;

    @Column(name = "no_show_recorded_at")
    private OffsetDateTime noShowRecordedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Booking() {
    }

    /** A new booking in {@code initial} (PENDING or CONFIRMED); inputs must already be validated. */
    Booking(UUID societyId, UUID facilityId, UUID flatId, UUID requestedByUserId, OffsetDateTime startAt,
            OffsetDateTime endAt, int attendees, BookingStatus initial, OffsetDateTime now) {
        super(societyId);
        if (facilityId == null || flatId == null || requestedByUserId == null || startAt == null
                || endAt == null || !startAt.isBefore(endAt) || attendees < 1 || initial == null
                || !initial.holdsWindow() || now == null) {
            throw new IllegalArgumentException("Invalid booking");
        }
        this.id = Uuids.v7();
        this.facilityId = facilityId;
        this.flatId = flatId;
        this.requestedByUserId = requestedByUserId;
        this.startAt = startAt.withOffsetSameInstant(ZoneOffset.UTC);
        this.endAt = endAt.withOffsetSameInstant(ZoneOffset.UTC);
        this.attendees = attendees;
        this.status = initial;
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    /** Whether {@code [startAt, endAt)} overlaps {@code [start, end)} (half-open: touching is not overlap). */
    boolean overlaps(OffsetDateTime start, OffsetDateTime end) {
        return startAt.isBefore(end) && start.isBefore(endAt);
    }

    void approve(UUID byUserId, OffsetDateTime when) {
        require(status == BookingStatus.PENDING, "Only a pending booking can be approved");
        this.status = BookingStatus.CONFIRMED;
        this.decidedByUserId = byUserId;
        this.decidedAt = when;
    }

    void reject(UUID byUserId, OffsetDateTime when) {
        require(status == BookingStatus.PENDING, "Only a pending booking can be rejected");
        this.status = BookingStatus.REJECTED;
        this.decidedByUserId = byUserId;
        this.decidedAt = when;
    }

    void cancel(UUID byUserId, OffsetDateTime when) {
        require(status.holdsWindow() && when.isBefore(startAt),
                "Only a pending or confirmed booking can be cancelled, before it starts");
        this.status = BookingStatus.CANCELLED;
        this.cancelledByUserId = byUserId;
        this.cancelledAt = when;
    }

    void markNoShow(UUID byUserId, OffsetDateTime when) {
        require(status == BookingStatus.CONFIRMED && !when.isBefore(endAt),
                "Only a confirmed booking whose end has passed can be a no-show");
        this.status = BookingStatus.NO_SHOW;
        this.noShowRecordedByUserId = byUserId;
        this.noShowRecordedAt = when;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getFacilityId() {
        return facilityId;
    }

    public UUID getFlatId() {
        return flatId;
    }

    public UUID getRequestedByUserId() {
        return requestedByUserId;
    }

    public OffsetDateTime getStartAt() {
        return startAt;
    }

    public OffsetDateTime getEndAt() {
        return endAt;
    }

    public int getAttendees() {
        return attendees;
    }

    public BookingStatus getStatus() {
        return status;
    }

    public UUID getDecidedByUserId() {
        return decidedByUserId;
    }

    public OffsetDateTime getDecidedAt() {
        return decidedAt;
    }

    public UUID getCancelledByUserId() {
        return cancelledByUserId;
    }

    public OffsetDateTime getCancelledAt() {
        return cancelledAt;
    }

    public UUID getNoShowRecordedByUserId() {
        return noShowRecordedByUserId;
    }

    public OffsetDateTime getNoShowRecordedAt() {
        return noShowRecordedAt;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
