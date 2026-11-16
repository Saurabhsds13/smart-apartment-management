package com.societix.facilitybooking.internal;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.BookingFilter;
import com.societix.facilitybooking.api.BookingInput;
import com.societix.facilitybooking.api.BookingService;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.api.BookingView;
import com.societix.facilitybooking.api.TakenInterval;
import com.societix.notification.api.NotificationPayload;
import com.societix.notification.api.NotificationService;
import com.societix.resident.api.FlatAssociationCheck;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link BookingService} (task 29.2; Req 12.2-12.11, BR5, ADR-5, Req 16.3).
 *
 * <p>Order of operations in every method: arm tenant isolation, resolve the actor and authorize at
 * the function level, then touch data. Bookings, facilities, and flats are always looked up with
 * the server-derived society id, so another Society's objects are not-found (Req 1.7). Times come
 * from the injected {@link Clock}, never from the caller.
 *
 * <p><strong>Conflict prevention (ADR-5).</strong> A request first runs an overlap pre-check
 * against pending and confirmed bookings (clean 409 in the common case), then inserts. Under
 * concurrency the pre-check can pass for two overlapping requests; the database exclusion
 * constraint {@code ex_bookings_no_overlap} then rejects the loser with SQLSTATE
 * {@value #SQLSTATE_EXCLUSION_VIOLATION}, mapped to the same 409, so at most one request holds
 * the window (Req 12.8). Stale concurrent transitions fail the {@code @Version} check and are
 * also reported as 409.
 *
 * <p>Audit actions (same transaction): {@code BOOKING_REQUESTED} (with the initial status),
 * {@code BOOKING_APPROVED}, {@code BOOKING_REJECTED}, {@code BOOKING_CANCELLED},
 * {@code BOOKING_NO_SHOW}. The requester receives an in-app notification on approve/reject.
 */
@Service
class BookingServiceImpl implements BookingService {

    static final String SQLSTATE_EXCLUSION_VIOLATION = "23P01";
    static final String EXCLUSION_CONSTRAINT = "ex_bookings_no_overlap";

    static final String REQUESTED = "BOOKING_REQUESTED";
    static final String APPROVED = "BOOKING_APPROVED";
    static final String REJECTED = "BOOKING_REJECTED";
    static final String CANCELLED = "BOOKING_CANCELLED";
    static final String NO_SHOW = "BOOKING_NO_SHOW";

    static final String OVERLAP = "The facility is already booked for an overlapping time. Choose another time.";
    static final String STALE = "The booking was changed by someone else. Reload and try again.";

    private static final String NOT_FOUND = "The requested resource was not found.";
    private static final UUID NONE = new UUID(0L, 0L);
    private static final Set<UUID> NO_FLATS_PLACEHOLDER = Set.of(NONE);
    private static final OffsetDateTime RANGE_START = OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime RANGE_END = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final DateTimeFormatter NOTICE_TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(BookableWindow.ZONE);
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final BookingRepository bookings;
    private final FacilityRepository facilities;
    private final PropertyStructureService properties;
    private final FlatAssociationCheck flatAssociations;
    private final ResidentAudience residents;
    private final NotificationService notifications;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    BookingServiceImpl(
            BookingRepository bookings,
            FacilityRepository facilities,
            PropertyStructureService properties,
            FlatAssociationCheck flatAssociations,
            ResidentAudience residents,
            NotificationService notifications,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.bookings = bookings;
        this.facilities = facilities;
        this.properties = properties;
        this.flatAssociations = flatAssociations;
        this.residents = residents;
        this.notifications = notifications;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ request

    @Override
    @Transactional
    public BookingView request(BookingInput input) {
        Actor actor = enter(Permission.BOOKING_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        if (input == null) {
            throw new ValidationException("booking", "required", "Booking details are required.");
        }
        // A missing, inactive, or other-Society facility is not-found (Req 1.7).
        Facility facility = facilities.findBySocietyIdAndId(societyId, input.facilityId() == null ? NONE : input.facilityId())
                .filter(Facility::isActive)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));

        List<ApiFieldError> errors = new ArrayList<>();
        FlatView flat = null;
        if (input.flatId() == null) {
            errors.add(new ApiFieldError("flatId", "required", "Choose the flat this booking is for."));
        } else {
            // A missing flat, another Society's flat, and a flat the resident does not occupy all
            // produce the same error, so nothing about other flats is disclosed (Req 1.7).
            boolean manager = hasSocietyScope(actor, Permission.BOOKING_MANAGE);
            flat = properties.findFlat(input.flatId())
                    .filter(f -> manager || flatAssociations.isActivelyAssociated(f.id(), actor.userId()))
                    .orElse(null);
            if (flat == null) {
                errors.add(new ApiFieldError("flatId", "not-associated",
                        "You can only book for a flat you are associated with."));
            }
        }
        int attendees = input.attendees() == null ? 1 : input.attendees();
        if (attendees < 1) {
            errors.add(new ApiFieldError("attendees", "range", "At least one attendee is required."));
        } else if (attendees > facility.getCapacity()) {
            errors.add(new ApiFieldError("attendees", "exceeds-capacity",
                    "This facility allows at most " + facility.getCapacity() + " attendees."));
        }
        OffsetDateTime now = now();
        BookableWindow window = BookableWindowCodec.fromJson(objectMapper, facility.getBookableWindow());
        Instant start = input.startAt() == null ? null : input.startAt().toInstant();
        Instant end = input.endAt() == null ? null : input.endAt().toInstant();
        window.check(start, end, now.toInstant()).ifPresent(v -> errors.add(windowError(v, window, start, end)));
        if (!errors.isEmpty()) {
            throw new ValidationException("The booking request is invalid.", errors);
        }

        OffsetDateTime startAt = input.startAt().withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime endAt = input.endAt().withOffsetSameInstant(ZoneOffset.UTC);
        if (bookings.existsOverlap(societyId, facility.getId(), BookingStatus.HOLDING, startAt, endAt, NONE)) {
            throw new ConflictException(OVERLAP); // Req 12.7
        }
        BookingStatus initial = facility.getApprovalPolicy() == ApprovalPolicy.AUTO
                ? BookingStatus.CONFIRMED   // Req 12.2
                : BookingStatus.PENDING;    // Req 12.3
        Booking b = new Booking(societyId, facility.getId(), flat.id(), actor.userId(), startAt, endAt,
                attendees, initial, now);
        save(b);
        record(actor, societyId, REQUESTED, b, null, summary(b));
        return toView(b, facility, flat);
    }

    // ------------------------------------------------------------------ manager transitions

    @Override
    @Transactional
    public BookingView approve(UUID bookingId) {
        Actor actor = enter(Permission.BOOKING_APPROVE);
        UUID societyId = tenantContext.currentSocietyId();
        Booking b = requireBooking(societyId, bookingId);
        if (b.getStatus() != BookingStatus.PENDING) {
            throw new ConflictException("Only a pending booking can be approved.");
        }
        OffsetDateTime now = now();
        if (!now.isBefore(b.getStartAt())) {
            throw new ConflictException("A booking that has already started can no longer be approved.");
        }
        // Req 12.4: approve only when no confirmed booking conflicts (the constraint already
        // guarantees this for pending holds; the check keeps the rule explicit).
        if (bookings.existsOverlap(societyId, b.getFacilityId(), Set.of(BookingStatus.CONFIRMED),
                b.getStartAt(), b.getEndAt(), b.getId())) {
            throw new ConflictException(OVERLAP);
        }
        Map<String, Object> before = summary(b);
        b.approve(actor.userId(), now);
        save(b);
        record(actor, societyId, APPROVED, b, before, summary(b));
        Facility facility = facilityOf(societyId, b);
        notifyRequester(societyId, b, facility, "BOOKING_APPROVED", "Your booking was approved");
        return toView(b, facility, flatOf(b));
    }

    @Override
    @Transactional
    public BookingView reject(UUID bookingId) {
        Actor actor = enter(Permission.BOOKING_APPROVE);
        UUID societyId = tenantContext.currentSocietyId();
        Booking b = requireBooking(societyId, bookingId);
        if (b.getStatus() != BookingStatus.PENDING) {
            throw new ConflictException("Only a pending booking can be rejected.");
        }
        Map<String, Object> before = summary(b);
        b.reject(actor.userId(), now()); // Req 12.5: REJECTED no longer holds the window
        save(b);
        record(actor, societyId, REJECTED, b, before, summary(b));
        Facility facility = facilityOf(societyId, b);
        notifyRequester(societyId, b, facility, "BOOKING_REJECTED", "Your booking was not approved");
        return toView(b, facility, flatOf(b));
    }

    @Override
    @Transactional
    public BookingView markNoShow(UUID bookingId) {
        Actor actor = enter(Permission.BOOKING_APPROVE);
        UUID societyId = tenantContext.currentSocietyId();
        Booking b = requireBooking(societyId, bookingId);
        if (b.getStatus() != BookingStatus.CONFIRMED) {
            throw new ConflictException("Only a confirmed booking can be recorded as a no-show.");
        }
        OffsetDateTime now = now();
        if (now.isBefore(b.getEndAt())) {
            throw new ConflictException("A no-show can be recorded only after the booking has ended.");
        }
        Map<String, Object> before = summary(b);
        b.markNoShow(actor.userId(), now); // Req 12.11: the record is retained
        save(b);
        record(actor, societyId, NO_SHOW, b, before, summary(b));
        return toView(b, facilityOf(societyId, b), flatOf(b));
    }

    // ------------------------------------------------------------------ cancel

    @Override
    @Transactional
    public BookingView cancel(UUID bookingId) {
        Actor actor = enter(Permission.BOOKING_MANAGE);
        UUID societyId = tenantContext.currentSocietyId();
        Booking b = requireBooking(societyId, bookingId);
        boolean allowed = hasSocietyScope(actor, Permission.BOOKING_MANAGE)
                || actor.userId().equals(b.getRequestedByUserId())
                || flatAssociations.isActivelyAssociated(b.getFlatId(), actor.userId());
        if (!allowed) {
            throw new NotFoundException(NOT_FOUND); // another flat's booking is not disclosed
        }
        // Req 12.10: only pending/confirmed, only before the start; otherwise nothing changes.
        if (!b.getStatus().holdsWindow()) {
            throw new ConflictException("Only a pending or confirmed booking can be cancelled.");
        }
        OffsetDateTime now = now();
        if (!now.isBefore(b.getStartAt())) {
            throw new ConflictException("A booking can be cancelled only before it starts.");
        }
        Map<String, Object> before = summary(b);
        b.cancel(actor.userId(), now); // Req 12.9: CANCELLED releases the window
        save(b);
        record(actor, societyId, CANCELLED, b, before, summary(b));
        return toView(b, facilityOf(societyId, b), flatOf(b));
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public BookingView get(UUID bookingId) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        Booking b = requireBooking(societyId, bookingId);
        if (!scope.sees(b)) {
            throw new NotFoundException(NOT_FOUND);
        }
        return toView(b, facilityOf(societyId, b), flatOf(b));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<BookingView> list(BookingFilter filter, int page, int size) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        BookingFilter f = filter == null ? BookingFilter.none() : filter;
        int clampedSize = PageQuery.clampSize(size);
        OffsetDateTime from = f.from() == null ? RANGE_START : f.from();
        OffsetDateTime to = f.to() == null ? RANGE_END : f.to();
        if (from.isAfter(to)) {
            throw new ValidationException("to", "before-from", "The end of the range must not precede its start.");
        }
        if (scope.none()) {
            return PageResponse.empty(clampedSize);
        }

        boolean restrictOwn;
        Set<UUID> flatIds;
        UUID userId;
        if (f.flatId() != null) {
            if (!scope.wholeSociety() && !scope.flatIds().contains(f.flatId())) {
                return PageResponse.empty(clampedSize);
            }
            restrictOwn = true;
            flatIds = Set.of(f.flatId());
            userId = NONE;
        } else if (scope.wholeSociety()) {
            restrictOwn = false;
            flatIds = NO_FLATS_PLACEHOLDER;
            userId = NONE;
        } else {
            restrictOwn = true;
            flatIds = scope.flatIds().isEmpty() ? NO_FLATS_PLACEHOLDER : scope.flatIds();
            userId = scope.userId();
        }
        Set<BookingStatus> statuses = f.status() == null ? EnumSet.allOf(BookingStatus.class) : EnumSet.of(f.status());
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), clampedSize,
                Sort.by("startAt").ascending().and(Sort.by("id").ascending()));
        Page<Booking> result = bookings.findPage(societyId, statuses, from, to,
                f.facilityId() != null, f.facilityId() == null ? NONE : f.facilityId(),
                restrictOwn, flatIds, userId, pageable);

        Map<UUID, Optional<Facility>> facilityCache = new HashMap<>();
        Map<UUID, Optional<FlatView>> flatCache = new HashMap<>();
        List<BookingView> views = result.getContent().stream()
                .map(b -> toView(b,
                        facilityCache.computeIfAbsent(b.getFacilityId(), id -> facilities.findBySocietyIdAndId(societyId, id))
                                .orElse(null),
                        flatCache.computeIfAbsent(b.getFlatId(), properties::findFlat).orElse(null)))
                .toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public List<TakenInterval> availability(UUID facilityId, LocalDate date) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        Facility facility = facilities.findBySocietyIdAndId(societyId, facilityId == null ? NONE : facilityId)
                .filter(fac -> fac.isActive() || scope.wholeSociety())
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        if (date == null) {
            throw new ValidationException("date", "required", "Choose a date.");
        }
        OffsetDateTime from = date.atStartOfDay(BookableWindow.ZONE).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime to = date.plusDays(1).atStartOfDay(BookableWindow.ZONE).toOffsetDateTime()
                .withOffsetSameInstant(ZoneOffset.UTC);
        return bookings.findHolding(societyId, facility.getId(), BookingStatus.HOLDING, from, to).stream()
                .map(b -> new TakenInterval(b.getStartAt(), b.getEndAt(), b.getStatus() == BookingStatus.PENDING))
                .toList();
    }

    // ------------------------------------------------------------------ helpers

    /** Which bookings the actor may read. */
    private record ViewScope(boolean wholeSociety, boolean none, UUID userId, Set<UUID> flatIds) {

        boolean sees(Booking b) {
            return wholeSociety || (!none && (flatIds.contains(b.getFlatId()) || userId.equals(b.getRequestedByUserId())));
        }
    }

    private ViewScope enterView() {
        Actor actor = enter(Permission.BOOKING_VIEW);
        if (hasSocietyScope(actor, Permission.BOOKING_VIEW)) {
            return new ViewScope(true, false, actor.userId(), Set.of());
        }
        boolean flatScope = actor.roles().stream()
                .anyMatch(role -> PermissionMatrix.scopeFor(role, Permission.BOOKING_VIEW) == PermissionScope.FLAT);
        if (!flatScope) {
            // ASSIGNED-only grant (Auditor): no assignment model yet, so fail closed.
            return new ViewScope(false, true, actor.userId(), Set.of());
        }
        return new ViewScope(false, false, actor.userId(), Set.copyOf(residents.activeFlatIdsOf(actor.userId())));
    }

    private Actor enter(Permission permission) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, permission);
        return actor;
    }

    private static boolean hasSocietyScope(Actor actor, Permission permission) {
        return actor.societyId().isPresent() && actor.roles().stream()
                .anyMatch(role -> PermissionMatrix.scopeFor(role, permission) == PermissionScope.SOCIETY);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
    }

    private Booking requireBooking(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return bookings.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private Facility facilityOf(UUID societyId, Booking b) {
        return facilities.findBySocietyIdAndId(societyId, b.getFacilityId()).orElse(null);
    }

    private FlatView flatOf(Booking b) {
        return properties.findFlat(b.getFlatId()).orElse(null);
    }

    /** Flushes so constraint and version failures surface here and map to 409. */
    private void save(Booking b) {
        try {
            bookings.saveAndFlush(b);
        } catch (ObjectOptimisticLockingFailureException stale) {
            throw new ConflictException(STALE);
        } catch (DataIntegrityViolationException violation) {
            if (isExclusionViolation(violation)) {
                throw new ConflictException(OVERLAP); // concurrent overlapping request lost (Req 12.8)
            }
            throw violation;
        }
    }

    /** Whether the failure is the booking exclusion constraint (SQLSTATE 23P01). */
    static boolean isExclusionViolation(Throwable failure) {
        Set<Throwable> seen = new LinkedHashSet<>();
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof SQLException sql && SQLSTATE_EXCLUSION_VIOLATION.equals(sql.getSQLState())) {
                return true;
            }
            if (t.getMessage() != null && t.getMessage().contains(EXCLUSION_CONSTRAINT)) {
                return true;
            }
        }
        return false;
    }

    private static ApiFieldError windowError(BookableWindow.Violation v, BookableWindow w, Instant start, Instant end) {
        return switch (v) {
            case INVALID_RANGE -> start == null
                    ? new ApiFieldError("startAt", "required", "Choose a start time.")
                    : end == null
                            ? new ApiFieldError("endAt", "required", "Choose an end time.")
                            : new ApiFieldError("endAt", "not-after-start", "The end must be after the start.");
            case IN_PAST -> new ApiFieldError("startAt", "in-past", "The start time must not be in the past.");
            case TOO_FAR_AHEAD -> new ApiFieldError("startAt", "too-far-ahead",
                    "Bookings can be made at most " + w.maxAdvanceDays() + " days ahead.");
            case OUTSIDE_HOURS -> new ApiFieldError("startAt", "outside-hours",
                    "Bookings must start and end on the same day between " + w.openTime().format(HH_MM)
                            + " and " + (w.closesAtMidnight() ? "24:00" : w.closeTime().format(HH_MM)) + " IST.");
            case MISALIGNED -> new ApiFieldError("startAt", "misaligned",
                    "Use times aligned to " + w.slotMinutes() + "-minute slots.");
            case TOO_SHORT -> new ApiFieldError("endAt", "too-short",
                    "A booking must last at least " + w.minDurationMinutes() + " minutes.");
            case TOO_LONG -> new ApiFieldError("endAt", "too-long",
                    "A booking can last at most " + w.maxDurationMinutes() + " minutes.");
        };
    }

    private void notifyRequester(UUID societyId, Booking b, Facility facility, String type, String title) {
        String name = facility == null ? "Facility" : facility.getName();
        notifications.createInApp(b.getRequestedByUserId(), societyId, new NotificationPayload(
                type, title, name + " on " + NOTICE_TIME.format(b.getStartAt()) + " IST",
                Map.of("bookingId", b.getId().toString(), "facilityId", b.getFacilityId().toString())));
    }

    private static BookingView toView(Booking b, Facility facility, FlatView flat) {
        return new BookingView(
                b.getId(),
                b.getFacilityId(),
                facility == null ? null : facility.getName(),
                b.getFlatId(),
                flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(),
                b.getRequestedByUserId(),
                b.getStartAt(),
                b.getEndAt(),
                b.getAttendees(),
                b.getStatus(),
                b.getDecidedByUserId(),
                b.getDecidedAt(),
                b.getCancelledByUserId(),
                b.getCancelledAt(),
                b.getNoShowRecordedByUserId(),
                b.getNoShowRecordedAt(),
                b.getCreatedAt(),
                b.getVersion());
    }

    /** Audit summary: references, window, and state only. */
    private static Map<String, Object> summary(Booking b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("facilityId", b.getFacilityId().toString());
        m.put("flatId", b.getFlatId().toString());
        m.put("startAt", b.getStartAt().toString());
        m.put("endAt", b.getEndAt().toString());
        m.put("attendees", b.getAttendees());
        m.put("status", b.getStatus().name());
        return m;
    }

    private void record(Actor actor, UUID societyId, String action, Booking b,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType("Booking")
                .targetId(b.getId().toString())
                .beforeSummary(json(before))
                .afterSummary(json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
