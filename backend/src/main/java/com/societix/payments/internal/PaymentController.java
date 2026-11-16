package com.societix.payments.internal;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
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
import com.societix.common.api.ValidationException;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AdjustmentResultView;
import com.societix.payments.api.LedgerEntryView;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.PaymentService;
import com.societix.payments.api.ReceiptSummaryView;
import com.societix.payments.api.ReceiptView;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.payments.api.RefundResultView;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * REST endpoints for manually recorded payments and receipts of the signed-in user's Society
 * (task 25.1; Req 9.1-9.4, 9.9). No endpoint takes a society id; scope comes from the session
 * (Req 1.2, BR1). Recording is bookkeeping only: nothing here collects money or claims gateway
 * verification (Req 9.4, BR7). Receipts are read-only afterwards (Req 9.8).
 */
@RestController
@RequestMapping("/api/v1/payments")
class PaymentController {

    private final PaymentService service;

    PaymentController(PaymentService service) {
        this.service = service;
    }

    /** Body of a manual payment record; field rules beyond presence are enforced by the service. */
    record RecordPaymentRequest(
            @NotNull UUID flatId,
            @NotBlank String externalReference,
            @NotNull BigDecimal amount,
            @NotNull LocalDate receivedOn,
            @NotBlank String method,
            List<UUID> invoiceIds,
            String notes) {

        RecordPaymentInput toInput() {
            PaymentMethod parsed;
            try {
                parsed = PaymentMethod.fromCode(method.strip());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("method", "invalid",
                        "Method must be one of cash, cheque, bank_transfer, upi, other.");
            }
            return new RecordPaymentInput(flatId, externalReference, amount, receivedOn, parsed, invoiceIds, notes);
        }
    }

    /** 201 with the receipt; 400 invalid input; 409 duplicate external reference. */
    @PostMapping
    ResponseEntity<ReceiptView> record(@Valid @RequestBody RecordPaymentRequest body) {
        ReceiptView created = service.recordPayment(body.toInput());
        return ResponseEntity.created(URI.create("/api/v1/payments/" + created.id())).body(created);
    }

    @GetMapping
    PageResponse<ReceiptSummaryView> list(
            @RequestParam(name = "flatId", required = false) UUID flatId,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listReceipts(flatId, from, to, page, size);
    }

    @GetMapping("/{id}")
    ReceiptView get(@PathVariable UUID id) {
        return service.getReceipt(id);
    }

    /** Body of an explicit, authorized adjustment; amount is signed, reason required (Req 9.8). */
    record AdjustmentRequest(@NotNull UUID flatId, UUID invoiceId, @NotNull BigDecimal amount,
            @NotBlank String reason) {
        AdjustmentInput toInput() {
            return new AdjustmentInput(flatId, invoiceId, amount, reason);
        }
    }

    /** 201 with the adjustment outcome; 400 invalid input; 409 would overdraw invoice/credit. */
    @PostMapping("/adjustments")
    ResponseEntity<AdjustmentResultView> adjust(@Valid @RequestBody AdjustmentRequest body) {
        AdjustmentResultView created = service.recordAdjustment(body.toInput());
        return ResponseEntity.created(URI.create("/api/v1/payment-ledger/" + created.ledgerEntryId())).body(created);
    }

    /** Body of a refund of unallocated credit; positive amount, reason required (Req 9.7). */
    record RefundRequest(@NotNull UUID flatId, @NotNull BigDecimal amount, @NotBlank String reason) {
        RefundInput toInput() {
            return new RefundInput(flatId, amount, reason);
        }
    }

    /** 201 with the refund outcome; 400 invalid input; 409 no credit / amount exceeds balance. */
    @PostMapping("/refunds")
    ResponseEntity<RefundResultView> refund(@Valid @RequestBody RefundRequest body) {
        RefundResultView created = service.recordRefund(body.toInput());
        return ResponseEntity.created(URI.create("/api/v1/payment-ledger/" + created.ledgerEntryId())).body(created);
    }

    /**
     * A flat's chronological, append-only payment ledger (statement). Scoped like receipts: society
     * roles see any flat; residents only their own flats (others not-found, Req 1.7).
     */
    @GetMapping("/ledger")
    List<LedgerEntryView> ledger(
            @RequestParam(name = "flatId") UUID flatId,
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.listLedger(flatId, from, to);
    }
}
