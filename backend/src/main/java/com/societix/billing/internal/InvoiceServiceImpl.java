package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.billing.api.InvoiceLineView;
import com.societix.billing.api.InvoiceRunResult;
import com.societix.billing.api.InvoiceService;
import com.societix.billing.api.InvoiceSummaryView;
import com.societix.billing.api.InvoiceView;
import com.societix.common.api.ConflictException;
import com.societix.common.api.Money;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link InvoiceService} (task 23.2; Req 8.5, 8.6, 8.9, 8.10, 22.5, 16.1).
 *
 * <p>Order of operations in every method: arm tenant isolation, resolve the actor and authorize,
 * then touch data. A run reads the flats and the in-effect rule versions, delegates all arithmetic
 * to the pure {@link ChargeEngine}, then persists invoices, lines and audit records in ONE
 * transaction: either the whole run commits or nothing does.
 *
 * <p>Idempotency (task 23.3; Req 8.11, BR2, Edge-ConcurrentInvoiceRuns): after authorization a run
 * takes a transaction-scoped advisory lock for its (Society, period) and is rejected with a conflict
 * (409) if any invoice of that period already exists, before anything is computed, written or
 * audited. Concurrent runs of the same period therefore serialize and the loser is rejected; the
 * UNIQUE {@code (society_id, flat_id, billing_period)} constraint remains the storage backstop. A
 * {@code NO_APPLICABLE_FLATS} run creates no invoice and so does NOT block a later run of the same
 * period (e.g. after rules or flats are added); it is only recorded in the audit trail.
 *
 * <p>No historical recalculation (Req 8.7, BR12): the service only ever inserts invoices and lines;
 * the billed facts are {@code updatable = false} and protected by V16 triggers. A new rule version
 * affects only periods whose as-of date (first day) is on/after its {@code effectiveFrom}, and an
 * already-billed period cannot be regenerated, even after a backdated version.
 */
@Service
class InvoiceServiceImpl implements InvoiceService {

    private static final String NOT_FOUND = "The requested resource was not found.";
    static final String ALREADY_EXISTS = "Invoices already exist for this billing period.";

    private final InvoiceRepository invoices;
    private final InvoiceLineRepository lines;
    private final ChargeRuleRepository rules;
    private final ChargeRuleVersionRepository versions;
    private final PropertyStructureService properties;
    private final ResidentAudience residents;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    InvoiceServiceImpl(
            InvoiceRepository invoices,
            InvoiceLineRepository lines,
            ChargeRuleRepository rules,
            ChargeRuleVersionRepository versions,
            PropertyStructureService properties,
            ResidentAudience residents,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.invoices = invoices;
        this.lines = lines;
        this.rules = rules;
        this.versions = versions;
        this.properties = properties;
        this.residents = residents;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ generation

    @Override
    @Transactional
    public InvoiceRunResult generateForPeriod(YearMonth period) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.INVOICE_GENERATE);
        if (period == null) {
            throw new ValidationException("billingPeriod", "required", "A billing period is required.");
        }
        UUID societyId = tenantContext.currentSocietyId();

        // Run-level idempotency guard (task 23.3; Req 8.11, BR2, Edge-ConcurrentInvoiceRuns):
        // serialize runs of this (Society, period), then refuse if the period is already billed.
        // Nothing has been read, computed, written or audited yet, so a rejected run leaves no trace.
        // An issued invoice is never recalculated by a re-run (Req 8.7, BR12).
        invoices.lockInvoiceRun(societyId + "|" + period);
        if (invoices.existsBySocietyIdAndBillingPeriod(societyId, period.toString())) {
            throw new ConflictException(ALREADY_EXISTS);
        }

        List<FlatView> flats = properties.listAllFlats();
        List<ChargeEngine.FlatInput> flatInputs = flats.stream()
                .map(f -> new ChargeEngine.FlatInput(f.id(), f.identifier(), f.areaSqFt()))
                .toList();
        List<ChargeEngine.RuleTerms> terms = inEffectTerms(societyId, ChargeEngine.asOfDate(period));
        List<ChargeEngine.FlatInvoice> computed = ChargeEngine.compute(period, flatInputs, terms);

        if (computed.isEmpty()) {
            // Req 8.8: nothing applicable. Every flat present is reported as skipped with its reason.
            List<InvoiceRunResult.SkippedFlat> skipped = flats.stream()
                    .sorted(Comparator.comparing(f -> f.id().toString()))
                    .map(f -> new InvoiceRunResult.SkippedFlat(f.id(), f.identifier(),
                            InvoiceRunResult.SkipReason.NO_CHARGE_RULE_IN_EFFECT))
                    .toList();
            InvoiceRunResult result = new InvoiceRunResult(period.toString(),
                    InvoiceRunResult.Outcome.NO_APPLICABLE_FLATS, flats.size(), 0, Money.ZERO, skipped);
            recordRun(actor, societyId, result);
            return result;
        }

        OffsetDateTime now = OffsetDateTime.now(clock);
        List<Invoice> newInvoices = new ArrayList<>(computed.size());
        List<InvoiceLine> newLines = new ArrayList<>();
        for (ChargeEngine.FlatInvoice fi : computed) {
            Invoice inv = new Invoice(societyId, fi.flatId(), period, fi.total(), json(fi.ruleSnapshot()),
                    actor.userId(), now);
            newInvoices.add(inv);
            for (ChargeEngine.Line l : fi.lines()) {
                newLines.add(new InvoiceLine(societyId, inv.getId(), l.lineNo(), l.type(), l.description(),
                        l.amount(), l.ruleVersionId(), json(l.calcInput())));
            }
        }
        try {
            invoices.saveAllAndFlush(newInvoices);
            lines.saveAllAndFlush(newLines);
        } catch (DataIntegrityViolationException duplicate) {
            // uq_invoices_society_flat_period: another run already billed this period (Req 8.11, BR2).
            throw new ConflictException(ALREADY_EXISTS);
        }

        BigDecimal runTotal = Money.sumLines(newInvoices.stream().map(Invoice::getTotal).toList());
        for (int i = 0; i < newInvoices.size(); i++) {
            recordInvoice(actor, societyId, newInvoices.get(i), computed.get(i));
        }
        InvoiceRunResult result = new InvoiceRunResult(period.toString(), InvoiceRunResult.Outcome.GENERATED,
                flats.size(), newInvoices.size(), runTotal, List.of());
        recordRun(actor, societyId, result);
        return result;
    }

    /** The version of every ACTIVE rule in effect on {@code asOf} (latest effectiveFrom <= asOf). */
    private List<ChargeEngine.RuleTerms> inEffectTerms(UUID societyId, LocalDate asOf) {
        List<ChargeEngine.RuleTerms> out = new ArrayList<>();
        for (ChargeRule rule : rules.findBySocietyIdAndActiveTrue(societyId)) {
            versions.findFirstBySocietyIdAndChargeRuleIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                            societyId, rule.getId(), asOf)
                    .ifPresent(v -> out.add(new ChargeEngine.RuleTerms(v.getId(), rule.getId(), rule.getName(),
                            v.getComputationType(), v.getAmount(), parse(v.getParams()), v.getEffectiveFrom(),
                            v.getDiscountType(), v.getDiscountValue(), v.getAdjustmentAmount(),
                            v.getAdjustmentReason())));
        }
        return out;
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public PageResponse<InvoiceSummaryView> listInvoices(YearMonth period, UUID flatId, int page, int size) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Order.desc("billingPeriod"), Sort.Order.asc("id")));
        String p = period == null ? null : period.toString();

        Set<UUID> flatFilter;
        if (scope.wholeSociety()) {
            flatFilter = flatId == null ? null : Set.of(flatId);
        } else {
            flatFilter = flatId == null ? scope.flatIds()
                    : scope.flatIds().contains(flatId) ? Set.of(flatId) : Set.of();
            if (flatFilter.isEmpty()) {
                return PageResponse.of(List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0);
            }
        }

        Page<Invoice> result;
        if (flatFilter == null) {
            result = p == null ? invoices.findBySocietyId(societyId, pageable)
                    : invoices.findBySocietyIdAndBillingPeriod(societyId, p, pageable);
        } else {
            result = p == null ? invoices.findBySocietyIdAndFlatIdIn(societyId, flatFilter, pageable)
                    : invoices.findBySocietyIdAndFlatIdInAndBillingPeriod(societyId, flatFilter, p, pageable);
        }
        Map<UUID, Optional<FlatView>> flats = new HashMap<>();
        List<InvoiceSummaryView> views = result.getContent().stream().map(inv -> {
            FlatView f = flats.computeIfAbsent(inv.getFlatId(), properties::findFlat).orElse(null);
            return new InvoiceSummaryView(inv.getId(), inv.getFlatId(),
                    f == null ? null : f.identifier(), f == null ? null : f.buildingName(),
                    inv.getBillingPeriod().toString(), inv.getTotal(), inv.getStatus(), inv.getCreatedAt());
        }).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public InvoiceView getInvoice(UUID invoiceId) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        if (invoiceId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        Invoice inv = invoices.findBySocietyIdAndId(societyId, invoiceId)
                .filter(i -> scope.wholeSociety() || scope.flatIds().contains(i.getFlatId()))
                .orElseThrow(() -> new NotFoundException(NOT_FOUND)); // other flats: not-found (Req 1.7)
        List<InvoiceLineView> lineViews = lines.findBySocietyIdAndInvoiceIdOrderByLineNoAsc(societyId, inv.getId())
                .stream()
                .sorted(Comparator.comparingInt(InvoiceLine::getLineNo))
                .map(l -> new InvoiceLineView(l.getId(), l.getLineNo(), l.getLineType(), l.getDescription(),
                        l.getAmount(), l.getRuleVersionId(), parse(l.getCalcInput())))
                .toList();
        FlatView f = properties.findFlat(inv.getFlatId()).orElse(null);
        return new InvoiceView(inv.getId(), inv.getFlatId(), f == null ? null : f.identifier(),
                f == null ? null : f.buildingName(), inv.getBillingPeriod().toString(), inv.getTotal(),
                inv.getStatus(), lineViews, parse(inv.getRuleSnapshot()), inv.getCreatedAt(), inv.getVersion());
    }

    // ------------------------------------------------------------------ helpers

    /** Which invoices the actor may see: the whole Society, or only the given flats. */
    private record ViewScope(boolean wholeSociety, Set<UUID> flatIds) {
    }

    /**
     * Arms isolation and requires DUES_VIEW. SOCIETY-scope roles (Society_Admin, Accountant) see the
     * whole Society; FLAT-scope roles (Owner, Tenant_Resident) see their actively associated flats.
     * An ASSIGNED-only grant (Auditor) sees nothing until an assignment model exists (fail closed).
     */
    private ViewScope enterView() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.DUES_VIEW);
        boolean society = actor.roles().stream().anyMatch(r ->
                PermissionMatrix.scopeFor(r, Permission.DUES_VIEW) == PermissionScope.SOCIETY);
        if (society) {
            return new ViewScope(true, Set.of());
        }
        boolean flat = actor.roles().stream().anyMatch(r ->
                PermissionMatrix.scopeFor(r, Permission.DUES_VIEW) == PermissionScope.FLAT);
        return new ViewScope(false, flat ? Set.copyOf(residents.activeFlatIdsOf(actor.userId())) : Set.of());
    }

    private void recordInvoice(Actor actor, UUID societyId, Invoice inv, ChargeEngine.FlatInvoice computed) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("flatId", inv.getFlatId());
        after.put("billingPeriod", inv.getBillingPeriod().toString());
        after.put("total", inv.getTotal().toPlainString());
        after.put("status", inv.getStatus().code());
        after.put("lineCount", computed.lines().size());
        after.put("ruleVersionIds", computed.lines().stream().map(ChargeEngine.Line::ruleVersionId)
                .distinct().map(UUID::toString).toList());
        record(actor, societyId, "INVOICE_GENERATED", "Invoice", inv.getId().toString(), after);
    }

    private void recordRun(Actor actor, UUID societyId, InvoiceRunResult result) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("billingPeriod", result.billingPeriod());
        after.put("outcome", result.outcome().name());
        after.put("flatCount", result.flatCount());
        after.put("invoiceCount", result.invoiceCount());
        after.put("totalAmount", result.totalAmount().toPlainString());
        after.put("skippedFlatCount", result.skippedFlats().size());
        record(actor, societyId, "INVOICE_RUN_COMPLETED", "InvoiceRun", result.billingPeriod(), after);
    }

    private void record(Actor actor, UUID societyId, String action, String targetType, String targetId,
                        Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType(targetType)
                .targetId(targetId)
                .afterSummary(json(after))
                .build());
    }

    private Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored JSON is not an object", e);
        }
    }

    private String json(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize JSON", e);
        }
    }
}
