package com.societix.billing.internal;

import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.billing.api.CollectionStatusService;
import com.societix.billing.api.CollectionStatusView;
import com.societix.common.api.PageQuery;
import com.societix.common.api.ValidationException;

/**
 * Collection status of the signed-in user's Society (task 24.1; Req 8.12). No parameter names a
 * society; scope comes from the session (Req 1.2, BR1).
 */
@RestController
@RequestMapping("/api/v1")
class CollectionStatusController {

    private static final String PERIOD_REGEX = "\\d{4}-(0[1-9]|1[0-2])";

    private final CollectionStatusService service;

    CollectionStatusController(CollectionStatusService service) {
        this.service = service;
    }

    /**
     * {@code GET /api/v1/collection-status?period=YYYY-MM&q=&page=&size=}; {@code period} omitted
     * means all periods.
     */
    @GetMapping("/collection-status")
    CollectionStatusView get(
            @RequestParam(name = "period", required = false) String period,
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        YearMonth p = period == null || period.isBlank() ? null : parsePeriod(period);
        return service.collectionStatus(p, q, page, size);
    }

    static YearMonth parsePeriod(String text) {
        String t = text.strip();
        if (!t.matches(PERIOD_REGEX)) {
            throw invalidPeriod();
        }
        try {
            return YearMonth.parse(t);
        } catch (DateTimeParseException e) {
            throw invalidPeriod();
        }
    }

    private static ValidationException invalidPeriod() {
        return new ValidationException("period", "format", "Period must be a month in the form YYYY-MM.");
    }
}
