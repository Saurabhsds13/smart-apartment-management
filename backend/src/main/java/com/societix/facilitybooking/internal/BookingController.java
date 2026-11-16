package com.societix.facilitybooking.internal;

import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.facilitybooking.api.BookingFilter;
import com.societix.facilitybooking.api.BookingInput;
import com.societix.facilitybooking.api.BookingService;
import com.societix.facilitybooking.api.BookingStatus;
import com.societix.facilitybooking.api.BookingView;
import com.societix.facilitybooking.api.TakenInterval;

/**
 * REST endpoints for facility bookings of the signed-in user's Society (task 29.2; Req 12.2-12.11).
 * No endpoint takes a society id; scope comes from the session (Req 1.2, BR1). Field validation
 * lives in the service so every caller gets the same field errors; overlaps, disallowed
 * transitions, and stale updates are 409.
 */
@RestController
@RequestMapping("/api/v1")
class BookingController {

    private final BookingService service;

    BookingController(BookingService service) {
        this.service = service;
    }

    record BookingRequest(UUID facilityId, UUID flatId, OffsetDateTime startAt, OffsetDateTime endAt,
                          Integer attendees) {
    }

    record FacilityBookingRequest(UUID flatId, OffsetDateTime startAt, OffsetDateTime endAt, Integer attendees) {
    }

    @GetMapping("/bookings")
    PageResponse<BookingView> list(
            @RequestParam(name = "facilityId", required = false) UUID facilityId,
            @RequestParam(name = "flatId", required = false) UUID flatId,
            @RequestParam(name = "status", required = false) BookingStatus status,
            @RequestParam(name = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(name = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.list(new BookingFilter(facilityId, flatId, status, from, to), page, size);
    }

    @GetMapping("/bookings/{id}")
    BookingView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/bookings")
    ResponseEntity<BookingView> create(@RequestBody BookingRequest body) {
        return created(service.request(new BookingInput(
                body.facilityId(), body.flatId(), body.startAt(), body.endAt(), body.attendees())));
    }

    /** Design-listed alias: book the facility named in the path. */
    @PostMapping("/facilities/{facilityId}/bookings")
    ResponseEntity<BookingView> createForFacility(@PathVariable UUID facilityId,
                                                  @RequestBody FacilityBookingRequest body) {
        return created(service.request(new BookingInput(
                facilityId, body.flatId(), body.startAt(), body.endAt(), body.attendees())));
    }

    /** Windows of the facility held on an IST date ({@code yyyy-MM-dd}); reveals no flat or user. */
    @GetMapping("/facilities/{facilityId}/availability")
    List<TakenInterval> availability(@PathVariable UUID facilityId,
                                     @RequestParam(name = "date")
                                     @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.availability(facilityId, date);
    }

    @PostMapping("/bookings/{id}/approve")
    BookingView approve(@PathVariable UUID id) {
        return service.approve(id);
    }

    @PostMapping("/bookings/{id}/reject")
    BookingView reject(@PathVariable UUID id) {
        return service.reject(id);
    }

    @PostMapping("/bookings/{id}/cancel")
    BookingView cancel(@PathVariable UUID id) {
        return service.cancel(id);
    }

    @PostMapping("/bookings/{id}/no-show")
    BookingView noShow(@PathVariable UUID id) {
        return service.markNoShow(id);
    }

    private static ResponseEntity<BookingView> created(BookingView view) {
        return ResponseEntity.created(URI.create("/api/v1/bookings/" + view.id())).body(view);
    }
}
