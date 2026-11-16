package com.societix.billing.internal;

import java.net.URI;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceService;
import com.societix.billing.api.InvoiceSummaryView;
import com.societix.billing.api.InvoiceView;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * REST endpoints for invoice runs and invoices of the signed-in user's Society (task 23.2;
 * Req 8.5, 8.6, 8.10). No endpoint takes a society id; scope comes from the session (Req 1.2, BR1).
 * Invoices are read-only over the API: an issued invoice is never edited (Req 8.7, BR12).
 */
@RestController
@RequestMapping("/api/v1")
class InvoiceController {

    private static final String PERIOD_REGEX = "\\d{4}-(0[1-9]|1[0-2])";

    private final InvoiceService service;

    InvoiceController(InvoiceService service) {
        this.service = service;
    }

    /** Body of an invoice run: the calendar month to bill, {@code YYYY-MM}. */
    record InvoiceRunRequest(@NotBlank @Pattern(regexp = PERIOD_REGEX) String billingPeriod) {
    }

    /**
     * Generates the invoices of a billing period. 201 when invoices were created; 200 with outcome
     * {@code NO_APPLICABLE_FLATS} when nothing applied; 409 when the period was already billed.
     */
    @PostMapping("/invoice-runs")
    ResponseEntity<InvoiceRunResult> run(@Valid @RequestBody InvoiceRunRequest body) {
        InvoiceRunResult result = service.generateForPeriod(parsePeriod(body.billingPeriod()));
        if (result.outcome() == InvoiceRunResult.Outcome.GENERATED) {
            return ResponseEntity.created(URI.create("/api/v1/invoices?period=" + result.billingPeriod()))
                    .body(result);
        }
        return ResponseEntity.status(HttpStatus.OK).body(result);
    }

    @GetMapping("/invoices")
    PageResponse<InvoiceSummaryView> list(
            @RequestParam(name = "period", required = false) String period,
            @RequestParam(name = "flatId", required = false) UUID flatId,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        YearMonth p = period == null || period.isBlank() ? null : parsePeriod(period);
        return service.listInvoices(p, flatId, page, size);
    }

    @GetMapping("/invoices/{id}")
    InvoiceView get(@PathVariable UUID id) {
        return service.getInvoice(id);
    }

    private static YearMonth parsePeriod(String text) {
        String t = text == null ? "" : text.strip();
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
        return new ValidationException("billingPeriod", "format", "Billing period must be a month in the form YYYY-MM.");
    }
}
