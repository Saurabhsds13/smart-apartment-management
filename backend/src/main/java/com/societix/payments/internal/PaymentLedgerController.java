package com.societix.payments.internal;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.payments.api.LedgerEntryView;
import com.societix.payments.api.PaymentService;

/**
 * Read endpoint for a flat's auditable, append-only payment ledger — its chronological statement
 * (task 25.3; Req 9.7). No endpoint takes a society id; scope comes from the session (Req 1.2,
 * BR1). Requires {@code DUES_VIEW}; society roles see any flat, residents only their own flats
 * (others not-found, Req 1.7). The same read is also exposed at {@code /api/v1/payments/ledger}.
 */
@RestController
@RequestMapping("/api/v1/payment-ledger")
class PaymentLedgerController {

    private final PaymentService service;

    PaymentLedgerController(PaymentService service) {
        this.service = service;
    }

    @GetMapping
    List<LedgerEntryView> list(
            @RequestParam(name = "flatId") UUID flatId,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.listLedger(flatId, from, to);
    }
}
