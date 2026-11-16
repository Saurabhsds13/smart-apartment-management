package com.societix.billing.internal;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.societix.billing.api.ChargeRuleService;
import com.societix.billing.api.ChargeRuleVersionInput;
import com.societix.billing.api.ChargeRuleVersionView;
import com.societix.billing.api.ChargeRuleView;
import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * REST endpoints for the charge rules of the signed-in user's Society (task 22.1; Req 8.1-8.4).
 * No endpoint takes a society id; scope comes from the session (Req 1.2, BR1). There is no endpoint
 * to edit or delete a version: changing terms means POSTing a new version (Req 8.4, BR11).
 */
@RestController
@RequestMapping("/api/v1/charge-rules")
class ChargeRuleController {

    private final ChargeRuleService service;

    ChargeRuleController(ChargeRuleService service) {
        this.service = service;
    }

    /** Terms of a version. Money is validated (positive, whole paisa) by the service, never rounded. */
    record VersionRequest(
            @NotNull ComputationType computationType,
            @NotNull BigDecimal amount,
            Map<String, Object> params,
            @NotNull LocalDate effectiveFrom,
            DiscountType discountType,
            BigDecimal discountValue,
            BigDecimal adjustmentAmount,
            @Size(max = 500) String adjustmentReason) {

        ChargeRuleVersionInput toInput() {
            return new ChargeRuleVersionInput(computationType, amount, params, effectiveFrom,
                    discountType, discountValue, adjustmentAmount, adjustmentReason);
        }
    }

    record CreateRuleRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @Valid VersionRequest version) {
    }

    record UpdateRuleRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull Boolean active) {
    }

    @GetMapping
    PageResponse<ChargeRuleView> list(
            @RequestParam(name = PageQuery.PARAM_PAGE, defaultValue = "0") int page,
            @RequestParam(name = PageQuery.PARAM_SIZE, defaultValue = "20") int size) {
        return service.listChargeRules(page, size);
    }

    @GetMapping("/{id}")
    ChargeRuleView get(@PathVariable UUID id) {
        return service.getChargeRule(id);
    }

    @PostMapping
    ResponseEntity<ChargeRuleView> create(@Valid @RequestBody CreateRuleRequest body) {
        ChargeRuleView created = service.createChargeRule(body.name(), body.version().toInput());
        return ResponseEntity.created(URI.create("/api/v1/charge-rules/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    ChargeRuleView update(@PathVariable UUID id, @Valid @RequestBody UpdateRuleRequest body) {
        return service.updateChargeRule(id, body.name(), body.active());
    }

    @PostMapping("/{id}/versions")
    ResponseEntity<ChargeRuleVersionView> addVersion(@PathVariable UUID id, @Valid @RequestBody VersionRequest body) {
        ChargeRuleVersionView created = service.addVersion(id, body.toInput());
        return ResponseEntity.created(URI.create("/api/v1/charge-rules/" + id)).body(created);
    }

    /** The version of the rule in effect on {@code date} (latest effectiveFrom on or before it). */
    @GetMapping("/{id}/versions/effective")
    ChargeRuleVersionView effective(
            @PathVariable UUID id,
            @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.versionEffectiveOn(id, date)
                .orElseThrow(() -> new NotFoundException("No version of this charge rule is effective on that date."));
    }
}
