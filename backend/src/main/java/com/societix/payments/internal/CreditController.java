package com.societix.payments.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.CreditAllocationResultView;
import com.societix.payments.api.CreditView;
import com.societix.payments.api.PaymentService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * REST endpoints for a flat's unallocated account credit and its allocation to invoices
 * (task 25.2; Req 9.5, 9.6). No endpoint takes a society id; scope comes from the session
 * (Req 1.2, BR1). Reading requires {@code DUES_VIEW}; allocating requires {@code PAYMENT_ADJUST}.
 */
@RestController
@RequestMapping("/api/v1/credits")
class CreditController {

    private final PaymentService service;

    CreditController(PaymentService service) {
        this.service = service;
    }

    /** Credit balances visible to the actor; {@code flatId} optionally narrows to one flat. */
    @GetMapping
    PageResponse<CreditView> list(
            @RequestParam(name = "flatId", required = false) UUID flatId,
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listCredits(flatId, page, size);
    }

    /** Body of a credit allocation; invoice selection is optional (defaults to all open invoices). */
    record AllocateCreditRequest(@NotNull UUID flatId, List<UUID> invoiceIds) {
        AllocateCreditInput toInput() {
            return new AllocateCreditInput(flatId, invoiceIds);
        }
    }

    /** 200 with the allocation outcome; 400 invalid input; 409 no credit / nothing outstanding. */
    @PostMapping("/allocate")
    CreditAllocationResultView allocate(@Valid @RequestBody AllocateCreditRequest body) {
        return service.allocateCredit(body.toInput());
    }
}
