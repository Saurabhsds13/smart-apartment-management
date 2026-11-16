package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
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
import com.societix.billing.api.InvoiceSettlementService;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PayableInvoice;
import com.societix.common.api.ConflictException;
import com.societix.common.api.Money;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.payments.api.AdjustmentInput;
import com.societix.payments.api.AdjustmentResultView;
import com.societix.payments.api.AllocateCreditInput;
import com.societix.payments.api.CreditAllocationResultView;
import com.societix.payments.api.CreditView;
import com.societix.payments.api.LedgerEntryView;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.PaymentService;
import com.societix.payments.api.PaymentVerification;
import com.societix.payments.api.ReceiptAllocationView;
import com.societix.payments.api.ReceiptSummaryView;
import com.societix.payments.api.ReceiptView;
import com.societix.payments.api.RecordPaymentInput;
import com.societix.payments.api.RefundInput;
import com.societix.payments.api.RefundResultView;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link PaymentService} (tasks 25.1, 25.2; Req 9.1-9.6, 9.9, 9.10, BR3, BR4, BR7).
 *
 * <p>Order of operations in every method: arm tenant isolation, resolve the actor and authorize,
 * then touch data. {@code recordPayment} runs in ONE transaction:
 * <ol>
 *   <li>validate input (amount positive and whole paisa, reference, date, method, flat);</li>
 *   <li>duplicate pre-check on the external reference (409), with the unique index as backstop;</li>
 *   <li>row-lock the target invoices through {@link InvoiceSettlementService} (ordered, no
 *       deadlocks); competing payments for the same invoice queue here, so the outstanding balance
 *       read next is exact;</li>
 *   <li>plan allocations oldest period first: {@code min(remaining, outstanding)} per invoice, so an
 *       invoice never goes below zero (Req 9.5, BR4);</li>
 *   <li>store receipt, payment, allocations, move invoice statuses, credit any overpayment excess to
 *       the flat and audit PAYMENT_RECORDED.</li>
 * </ol>
 * Nothing is persisted before every validation and the plan have succeeded, so a rejected payment
 * leaves no receipt (Req 9.2) and existing balances unchanged (Req 9.9).
 *
 * <p>Excess over the targeted outstanding balance is not discarded: it is added to the paying flat's
 * unallocated {@link AccountCredit} in the same transaction (Req 9.5, BR4), so the receipt's
 * {@code creditedAmount == unallocatedAmount} and money is conserved. Outstanding of an invoice =
 * total - sum(receipt_allocations) - sum(credit_allocations). An authorized actor later applies that
 * credit to invoices with {@link #allocateCredit} (Req 9.6).
 */
@Service
class PaymentServiceImpl implements PaymentService {

    private static final String NOT_FOUND = "The requested resource was not found.";
    static final String DUPLICATE_REFERENCE = "A payment with this reference has already been recorded.";
    static final int MAX_TARGET_INVOICES = 200;
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final LocalDate EARLIEST = LocalDate.of(1900, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(9999, 12, 31);

    private final ReceiptRepository receipts;
    private final PaymentRepository payments;
    private final ReceiptAllocationRepository allocations;
    private final AccountCreditRepository credits;
    private final CreditEntryRepository creditEntries;
    private final CreditAllocationRepository creditAllocations;
    private final PaymentLedgerEntryRepository ledger;
    private final InvoiceSettlementService settlement;
    private final PropertyStructureService properties;
    private final ResidentAudience residents;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    PaymentServiceImpl(
            ReceiptRepository receipts,
            PaymentRepository payments,
            ReceiptAllocationRepository allocations,
            AccountCreditRepository credits,
            CreditEntryRepository creditEntries,
            CreditAllocationRepository creditAllocations,
            PaymentLedgerEntryRepository ledger,
            InvoiceSettlementService settlement,
            PropertyStructureService properties,
            ResidentAudience residents,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper,
            Clock clock) {
        this.receipts = receipts;
        this.payments = payments;
        this.allocations = allocations;
        this.credits = credits;
        this.creditEntries = creditEntries;
        this.creditAllocations = creditAllocations;
        this.ledger = ledger;
        this.settlement = settlement;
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

    // ------------------------------------------------------------------ record

    @Override
    @Transactional
    public ReceiptView recordPayment(RecordPaymentInput in) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PAYMENT_RECORD);
        if (in == null) {
            throw new ValidationException("payment", "required", "Payment details are required.");
        }
        UUID societyId = tenantContext.currentSocietyId();

        if (in.flatId() == null) {
            throw new ValidationException("flatId", "required", "A flat is required.");
        }
        String reference = in.externalReference() == null ? "" : in.externalReference().strip();
        if (reference.isEmpty() || reference.length() > 100) {
            throw new ValidationException("externalReference", "length",
                    "The payment reference must be 1 to 100 characters.");
        }
        BigDecimal amount = Money.requireWholePaisa("amount", in.amount(), true);
        if (amount.signum() <= 0) {
            throw new ValidationException("amount", "positive", "The amount must be greater than zero.");
        }
        if (in.receivedOn() == null) {
            throw new ValidationException("receivedOn", "required", "The date received is required.");
        }
        if (in.receivedOn().isAfter(LocalDate.now(clock.withZone(IST)))) {
            throw new ValidationException("receivedOn", "future", "The date received cannot be in the future.");
        }
        if (in.method() == null) {
            throw new ValidationException("method", "required", "A payment method is required.");
        }
        String notes = in.notes() == null || in.notes().isBlank() ? null : in.notes().strip();
        if (notes != null && notes.length() > 500) {
            throw new ValidationException("notes", "length", "Notes can be at most 500 characters.");
        }
        Set<UUID> targetIds = new LinkedHashSet<>();
        if (in.invoiceIds() != null) {
            for (UUID id : in.invoiceIds()) {
                if (id == null) {
                    throw new ValidationException("invoiceIds", "invalid", "Invoice ids must not be empty.");
                }
                targetIds.add(id);
            }
        }
        if (targetIds.size() > MAX_TARGET_INVOICES) {
            throw new ValidationException("invoiceIds", "too-many", "Too many invoices were selected.");
        }
        FlatView flat = properties.findFlat(in.flatId()).orElseThrow(() ->
                new ValidationException("flatId", "unknown", "The selected flat was not found."));

        // Duplicate reference (Req 9.9, BR3): reject before touching any balance.
        if (receipts.existsByReference(societyId, reference)) {
            throw new ConflictException(DUPLICATE_REFERENCE);
        }

        // Lock and validate the targets, then plan the allocation. Nothing is stored yet.
        List<PayableInvoice> targets = lockTargets(flat.id(), targetIds);
        Map<UUID, BigDecimal> alreadyAllocated = outstandingBase(societyId,
                targets.stream().map(PayableInvoice::id).toList());
        OffsetDateTime now = OffsetDateTime.now(clock);
        Receipt receipt = new Receipt(societyId, flat.id(), reference, amount, in.receivedOn(), notes,
                actor.userId(), now);
        List<Planned> plan = plan(receipt.getId(), societyId, amount, targets, alreadyAllocated, now);

        try {
            receipts.saveAndFlush(receipt);
        } catch (DataIntegrityViolationException duplicate) {
            // ux_receipts_society_reference: a concurrent request recorded the same reference first.
            throw new ConflictException(DUPLICATE_REFERENCE);
        }
        payments.save(new Payment(societyId, receipt.getId(), amount, in.method(), now));
        List<ReceiptAllocation> stored = plan.stream().map(Planned::allocation).toList();
        if (!stored.isEmpty()) {
            allocations.saveAllAndFlush(stored);
        }
        for (Planned p : plan) {
            if (p.newStatus() != p.invoice().status()) {
                settlement.updateStatus(p.invoice().id(), p.newStatus());
            }
        }

        // Req 9.7: journal every money movement of this payment in the same transaction. The cash
        // received (a 'payment' entry) and each invoice reduction (a 'receipt_allocation' entry).
        ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.PAYMENT, amount,
                receipt.getId(), null, null, actor.userId(), now));
        for (ReceiptAllocation a : stored) {
            ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.RECEIPT_ALLOCATION,
                    a.getAmount(), a.getId(), a.getInvoiceId(), null, actor.userId(), now));
        }

        // Req 9.5, BR4: any excess over the targeted outstanding becomes unallocated account credit
        // for the flat, in this same transaction; it is never discarded.
        BigDecimal allocated = Money.sumLines(stored.stream().map(ReceiptAllocation::getAmount).toList());
        BigDecimal excess = amount.subtract(allocated).setScale(Money.SCALE);
        if (excess.signum() > 0) {
            AccountCredit credit = credits.lockBySocietyIdAndFlatId(societyId, flat.id())
                    .orElseGet(() -> credits.saveAndFlush(new AccountCredit(societyId, flat.id(), now)));
            credit.addCredit(excess);
            credits.saveAndFlush(credit);
            CreditEntry entry = creditEntries.save(new CreditEntry(societyId, credit.getId(), receipt.getId(),
                    excess, actor.userId(), now));
            // Req 9.7: the created credit is a 'credit_created' ledger entry (flat-level, no invoice).
            ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.CREDIT_CREATED, excess,
                    entry.getId(), null, null, actor.userId(), now));
        }

        Map<UUID, PayableInvoice> byId = new HashMap<>();
        targets.forEach(t -> byId.put(t.id(), t));
        ReceiptView view = view(receipt, in.method(), stored, byId, flat);
        recordAudit(actor, societyId, receipt, in.method(), view);
        return view;
    }

    /**
     * Outstanding-base per invoice = receipt allocations + credit allocations already stored. The
     * caller holds the invoices' row locks, so these sums are race-free (Req 9.5, 9.6).
     */
    private Map<UUID, BigDecimal> outstandingBase(UUID societyId, List<UUID> invoiceIds) {
        Map<UUID, BigDecimal> base = new HashMap<>();
        if (invoiceIds.isEmpty()) {
            return base;
        }
        for (InvoiceAllocatedTotal t : allocations.sumByInvoice(societyId, invoiceIds)) {
            base.merge(t.invoiceId(), t.total(), BigDecimal::add);
        }
        for (InvoiceCreditTotal t : creditAllocations.sumByInvoice(societyId, invoiceIds)) {
            base.merge(t.invoiceId(), t.total(), BigDecimal::add);
        }
        // Req 9.8: a signed adjustment movement also changes outstanding (positive reduces it). The
        // invoice's billed total and lines are untouched; the outstanding is derived here.
        for (InvoiceCreditTotal t : ledger.sumAdjustmentsByInvoice(societyId, invoiceIds)) {
            base.merge(t.invoiceId(), t.total(), BigDecimal::add);
        }
        return base;
    }

    private List<PayableInvoice> lockTargets(UUID flatId, Set<UUID> targetIds) {
        if (targetIds.isEmpty()) {
            return settlement.lockOpenInvoicesOfFlat(flatId);
        }
        List<PayableInvoice> locked = settlement.lockInvoices(targetIds);
        if (locked.size() != targetIds.size()) {
            throw new ValidationException("invoiceIds", "not-found", "One or more invoices were not found.");
        }
        for (PayableInvoice inv : locked) {
            if (!inv.flatId().equals(flatId)) {
                throw new ValidationException("invoiceIds", "other-flat",
                        "Every invoice must belong to the paying flat.");
            }
            if (inv.status() == InvoiceStatus.VOID) {
                throw new ValidationException("invoiceIds", "void", "A void invoice cannot be paid.");
            }
        }
        return locked;
    }

    /** One invoice's share of the payment and the status it ends in. */
    private record Planned(PayableInvoice invoice, ReceiptAllocation allocation, InvoiceStatus newStatus) {
    }

    /** Oldest period first: each invoice gets min(remaining, outstanding); never below zero. */
    private static List<Planned> plan(UUID receiptId, UUID societyId, BigDecimal amount,
            List<PayableInvoice> targets, Map<UUID, BigDecimal> alreadyAllocated, OffsetDateTime now) {
        List<Planned> out = new ArrayList<>();
        BigDecimal remaining = amount;
        for (PayableInvoice inv : targets) {
            if (remaining.signum() == 0) {
                break;
            }
            BigDecimal before = alreadyAllocated.getOrDefault(inv.id(), Money.ZERO);
            BigDecimal outstanding = inv.total().subtract(before).max(Money.ZERO);
            BigDecimal apply = remaining.min(outstanding);
            if (apply.signum() <= 0) {
                continue;
            }
            remaining = remaining.subtract(apply);
            boolean settled = outstanding.subtract(apply).signum() == 0;
            out.add(new Planned(inv, new ReceiptAllocation(societyId, receiptId, inv.id(), apply, now),
                    settled ? InvoiceStatus.PAID : InvoiceStatus.PARTIALLY_PAID));
        }
        return out;
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ReceiptSummaryView> listReceipts(UUID flatId, LocalDate receivedFrom, LocalDate receivedTo,
            int page, int size) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by(Sort.Order.desc("receivedOn"), Sort.Order.desc("createdAt"), Sort.Order.asc("id")));
        LocalDate from = receivedFrom == null ? EARLIEST : receivedFrom;
        LocalDate to = receivedTo == null ? LATEST : receivedTo;
        if (from.isAfter(to)) {
            throw new ValidationException("receivedFrom", "range", "The start date must not be after the end date.");
        }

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
        Page<Receipt> result = flatFilter == null
                ? receipts.findBySocietyIdAndReceivedOnBetween(societyId, from, to, pageable)
                : receipts.findBySocietyIdAndFlatIdInAndReceivedOnBetween(societyId, flatFilter, from, to, pageable);

        Map<UUID, PaymentMethod> methods = methodsOf(societyId, result.getContent());
        Map<UUID, Optional<FlatView>> flats = new HashMap<>();
        List<ReceiptSummaryView> views = result.getContent().stream().map(r -> {
            FlatView f = flats.computeIfAbsent(r.getFlatId(), properties::findFlat).orElse(null);
            return new ReceiptSummaryView(r.getId(), r.getFlatId(), f == null ? null : f.identifier(),
                    f == null ? null : f.buildingName(), r.getExternalReference(), r.getAmount(), r.getReceivedOn(),
                    methods.get(r.getId()), PaymentVerification.MANUAL, r.getCreatedAt());
        }).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public ReceiptView getReceipt(UUID receiptId) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        if (receiptId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        Receipt r = receipts.findBySocietyIdAndId(societyId, receiptId)
                .filter(x -> scope.wholeSociety() || scope.flatIds().contains(x.getFlatId()))
                .orElseThrow(() -> new NotFoundException(NOT_FOUND)); // other flats: not-found (Req 1.7)
        List<ReceiptAllocation> stored = allocations.findBySocietyIdAndReceiptIdIn(societyId, List.of(r.getId()));
        Map<UUID, PayableInvoice> invoices = new HashMap<>();
        settlement.findInvoices(stored.stream().map(ReceiptAllocation::getInvoiceId).toList())
                .forEach(i -> invoices.put(i.id(), i));
        PaymentMethod method = methodsOf(societyId, List.of(r)).get(r.getId());
        FlatView f = properties.findFlat(r.getFlatId()).orElse(null);
        return view(r, method, stored, invoices, f);
    }

    // ------------------------------------------------------------------ credit

    @Override
    @Transactional
    public CreditAllocationResultView allocateCredit(AllocateCreditInput in) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PAYMENT_ADJUST);
        if (in == null || in.flatId() == null) {
            throw new ValidationException("flatId", "required", "A flat is required.");
        }
        UUID societyId = tenantContext.currentSocietyId();
        FlatView flat = properties.findFlat(in.flatId()).orElseThrow(() ->
                new ValidationException("flatId", "unknown", "The selected flat was not found."));

        Set<UUID> targetIds = new LinkedHashSet<>();
        if (in.invoiceIds() != null) {
            for (UUID id : in.invoiceIds()) {
                if (id == null) {
                    throw new ValidationException("invoiceIds", "invalid", "Invoice ids must not be empty.");
                }
                targetIds.add(id);
            }
        }
        if (targetIds.size() > MAX_TARGET_INVOICES) {
            throw new ValidationException("invoiceIds", "too-many", "Too many invoices were selected.");
        }

        // Lock the credit first, then the invoices (stable order: credit row, then invoices by
        // period/id) so a payment overpaying the same flat cannot interleave mid-allocation.
        AccountCredit credit = credits.lockBySocietyIdAndFlatId(societyId, flat.id())
                .orElseThrow(() -> new ConflictException("The flat has no account credit to allocate."));
        if (credit.getBalance().signum() <= 0) {
            throw new ConflictException("The flat has no unallocated credit to allocate.");
        }
        List<PayableInvoice> targets = lockTargets(flat.id(), targetIds);
        Map<UUID, BigDecimal> alreadyAllocated = outstandingBase(societyId,
                targets.stream().map(PayableInvoice::id).toList());

        OffsetDateTime now = OffsetDateTime.now(clock);
        BigDecimal remaining = credit.getBalance();
        List<CreditAllocation> stored = new ArrayList<>();
        List<ReceiptAllocationView> lines = new ArrayList<>();
        for (PayableInvoice inv : targets) {
            if (remaining.signum() == 0) {
                break;
            }
            BigDecimal before = alreadyAllocated.getOrDefault(inv.id(), Money.ZERO);
            BigDecimal outstanding = inv.total().subtract(before).max(Money.ZERO);
            BigDecimal apply = remaining.min(outstanding);
            if (apply.signum() <= 0) {
                continue;
            }
            remaining = remaining.subtract(apply);
            boolean settled = outstanding.subtract(apply).signum() == 0;
            stored.add(new CreditAllocation(societyId, credit.getId(), inv.id(), apply, actor.userId(), now));
            lines.add(new ReceiptAllocationView(inv.id(), inv.billingPeriod(), apply));
            settlement.updateStatus(inv.id(), settled ? InvoiceStatus.PAID : InvoiceStatus.PARTIALLY_PAID);
        }

        BigDecimal applied = Money.sumLines(stored.stream().map(CreditAllocation::getAmount).toList());
        if (applied.signum() == 0) {
            throw new ConflictException("The selected invoices have nothing outstanding to allocate credit to.");
        }
        credit.allocate(applied);
        credits.saveAndFlush(credit);
        creditAllocations.saveAllAndFlush(stored);
        // Req 9.7: journal each credit application to an invoice as a 'credit_allocation' entry.
        for (CreditAllocation a : stored) {
            ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.CREDIT_ALLOCATION,
                    a.getAmount(), a.getId(), a.getInvoiceId(), null, actor.userId(), now));
        }

        lines.sort(java.util.Comparator
                .comparing(ReceiptAllocationView::billingPeriod,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                .thenComparing(v -> v.invoiceId().toString()));
        recordCreditAudit(actor, societyId, credit, applied, lines);
        return new CreditAllocationResultView(credit.getId(), flat.id(), List.copyOf(lines), applied,
                credit.getBalance());
    }

    // ------------------------------------------------------------ adjustments / refunds

    @Override
    @Transactional
    public AdjustmentResultView recordAdjustment(AdjustmentInput in) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PAYMENT_ADJUST);
        if (in == null || in.flatId() == null) {
            throw new ValidationException("flatId", "required", "A flat is required.");
        }
        UUID societyId = tenantContext.currentSocietyId();
        String reason = requireReason(in.reason());
        BigDecimal amount = Money.requireWholePaisa("amount", in.amount(), true);
        if (amount.signum() == 0) {
            throw new ValidationException("amount", "non-zero", "The adjustment amount must not be zero.");
        }
        FlatView flat = properties.findFlat(in.flatId()).orElseThrow(() ->
                new ValidationException("flatId", "unknown", "The selected flat was not found."));

        OffsetDateTime now = OffsetDateTime.now(clock);
        // Lock the credit row first (stable order: credit then invoice) so a concurrent overpayment
        // or allocation cannot interleave mid-adjustment.
        AccountCredit credit = credits.lockBySocietyIdAndFlatId(societyId, flat.id()).orElse(null);

        PaymentLedgerEntry entry;
        if (in.invoiceId() == null) {
            // Flat-level credit adjustment: positive adds credit, negative removes it (never < 0).
            if (amount.signum() < 0) {
                BigDecimal remove = amount.negate();
                if (credit == null || credit.getBalance().compareTo(remove) < 0) {
                    throw new ConflictException("The adjustment would drive the credit balance below zero.");
                }
                credit.allocate(remove);
                credits.saveAndFlush(credit);
            } else {
                if (credit == null) {
                    credit = credits.saveAndFlush(new AccountCredit(societyId, flat.id(), now));
                }
                credit.addCredit(amount);
                credits.saveAndFlush(credit);
            }
            entry = ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.ADJUSTMENT,
                    amount, null, null, reason, actor.userId(), now));
        } else {
            // Invoice-scoped adjustment: never rewrite the invoice's billed total/lines (Req 9.8,
            // BR12). The signed movement changes the DERIVED outstanding, never below zero or above
            // the billed total's remaining; only the status moves.
            List<PayableInvoice> locked = settlement.lockInvoices(Set.of(in.invoiceId()));
            if (locked.isEmpty()) {
                throw new ValidationException("invoiceId", "not-found", "The invoice was not found.");
            }
            PayableInvoice inv = locked.get(0);
            if (!inv.flatId().equals(flat.id())) {
                throw new ValidationException("invoiceId", "other-flat",
                        "The invoice must belong to the adjusted flat.");
            }
            if (inv.status() == InvoiceStatus.VOID) {
                throw new ValidationException("invoiceId", "void", "A void invoice cannot be adjusted.");
            }
            BigDecimal base = outstandingBase(societyId, List.of(inv.id())).getOrDefault(inv.id(), Money.ZERO);
            BigDecimal outstanding = inv.total().subtract(base).setScale(Money.SCALE);
            BigDecimal nextOutstanding = outstanding.subtract(amount).setScale(Money.SCALE);
            if (nextOutstanding.signum() < 0) {
                throw new ConflictException("The adjustment would drive the invoice below zero.");
            }
            if (nextOutstanding.compareTo(inv.total()) > 0) {
                throw new ConflictException("The adjustment would exceed the invoice's billed total.");
            }
            entry = ledger.save(new PaymentLedgerEntry(societyId, flat.id(), LedgerEntryType.ADJUSTMENT,
                    amount, null, inv.id(), reason, actor.userId(), now));
            InvoiceStatus next = nextOutstanding.signum() == 0 ? InvoiceStatus.PAID
                    : base.add(amount).signum() == 0 ? InvoiceStatus.ISSUED : InvoiceStatus.PARTIALLY_PAID;
            if (next != inv.status()) {
                settlement.updateStatus(inv.id(), next);
            }
        }

        BigDecimal balance = credit == null ? Money.ZERO : credit.getBalance();
        recordAdjustmentAudit(actor, societyId, flat.id(), entry, balance, reason);
        return new AdjustmentResultView(entry.getId(), flat.id(), in.invoiceId(), amount, balance);
    }

    @Override
    @Transactional
    public RefundResultView recordRefund(RefundInput in) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PAYMENT_ADJUST);
        if (in == null || in.flatId() == null) {
            throw new ValidationException("flatId", "required", "A flat is required.");
        }
        UUID societyId = tenantContext.currentSocietyId();
        String reason = requireReason(in.reason());
        BigDecimal amount = Money.requireWholePaisa("amount", in.amount(), true);
        if (amount.signum() <= 0) {
            throw new ValidationException("amount", "positive", "The refund amount must be greater than zero.");
        }
        FlatView flat = properties.findFlat(in.flatId()).orElseThrow(() ->
                new ValidationException("flatId", "unknown", "The selected flat was not found."));

        // Req 9.7, BR4: returning overpayment reduces the unallocated credit balance (never < 0) and
        // is recorded explicitly; it is never silently discarded.
        AccountCredit credit = credits.lockBySocietyIdAndFlatId(societyId, flat.id())
                .orElseThrow(() -> new ConflictException("The flat has no account credit to refund."));
        if (credit.getBalance().compareTo(amount) < 0) {
            throw new ConflictException("The refund amount exceeds the flat's unallocated credit.");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        credit.allocate(amount);
        credits.saveAndFlush(credit);
        PaymentLedgerEntry entry = ledger.save(new PaymentLedgerEntry(societyId, flat.id(),
                LedgerEntryType.REFUND, amount.negate(), credit.getId(), null, reason, actor.userId(), now));

        recordRefundAudit(actor, societyId, flat.id(), entry, amount, credit.getBalance(), reason);
        return new RefundResultView(entry.getId(), flat.id(), amount, credit.getBalance());
    }

    @Override
    @Transactional(readOnly = true)
    public List<LedgerEntryView> listLedger(UUID flatId, LocalDate from, LocalDate to) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        if (flatId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        if (!scope.wholeSociety() && !scope.flatIds().contains(flatId)) {
            throw new NotFoundException(NOT_FOUND); // other flats: not-found (Req 1.7)
        }
        // Confirm the flat exists in this Society (not-found otherwise, keeping reads consistent).
        properties.findFlat(flatId).orElseThrow(() -> new NotFoundException(NOT_FOUND));
        LocalDate fromDate = from == null ? EARLIEST : from;
        LocalDate toDate = to == null ? LATEST : to;
        if (fromDate.isAfter(toDate)) {
            throw new ValidationException("from", "range", "The start date must not be after the end date.");
        }
        OffsetDateTime fromTs = fromDate.atStartOfDay(IST).toOffsetDateTime();
        OffsetDateTime toTs = toDate.plusDays(1).atStartOfDay(IST).toOffsetDateTime().minusNanos(1);
        return ledger.findBySocietyIdAndFlatIdInAndCreatedAtBetweenOrderBySeqAsc(
                        societyId, Set.of(flatId), fromTs, toTs).stream()
                .map(PaymentServiceImpl::ledgerView)
                .toList();
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.strip();
        if (trimmed.isEmpty() || trimmed.length() > 500) {
            throw new ValidationException("reason", "length", "A reason of 1 to 500 characters is required.");
        }
        return trimmed;
    }

    private static LedgerEntryView ledgerView(PaymentLedgerEntry e) {
        return new LedgerEntryView(e.getId(), e.getFlatId(),
                com.societix.payments.api.LedgerEntryType.valueOf(e.getEntryType().name()),
                e.getAmount(), e.getRefId(), e.getInvoiceId(), e.getReason(), e.getCreatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public CreditView getCredit(UUID flatId) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        if (flatId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        if (!scope.wholeSociety() && !scope.flatIds().contains(flatId)) {
            throw new NotFoundException(NOT_FOUND); // other flats: not-found (Req 1.7)
        }
        FlatView f = properties.findFlat(flatId).orElseThrow(() -> new NotFoundException(NOT_FOUND));
        AccountCredit credit = credits.findBySocietyIdAndFlatId(societyId, flatId).orElse(null);
        return creditView(credit, f);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<CreditView> listCredits(UUID flatId, int page, int size) {
        ViewScope scope = enterView();
        UUID societyId = tenantContext.currentSocietyId();
        int pageNo = PageQuery.normalizePage(page);
        int pageSize = PageQuery.clampSize(size);

        Set<UUID> flatFilter;
        if (scope.wholeSociety()) {
            flatFilter = flatId == null ? null : Set.of(flatId);
        } else {
            flatFilter = flatId == null ? scope.flatIds()
                    : scope.flatIds().contains(flatId) ? Set.of(flatId) : Set.of();
            if (flatFilter.isEmpty()) {
                return PageResponse.of(List.of(), pageNo, pageSize, 0);
            }
        }
        List<AccountCredit> rows = flatFilter == null
                ? credits.findAll().stream().filter(c -> societyId.equals(c.getSocietyId())).toList()
                : credits.findBySocietyIdAndFlatIdIn(societyId, flatFilter);
        List<CreditView> views = rows.stream()
                .sorted(java.util.Comparator.comparing(c -> c.getFlatId().toString()))
                .map(c -> creditView(c, properties.findFlat(c.getFlatId()).orElse(null)))
                .toList();
        int from = Math.min(pageNo * pageSize, views.size());
        int to = Math.min(from + pageSize, views.size());
        return PageResponse.of(views.subList(from, to), pageNo, pageSize, views.size());
    }

    private static CreditView creditView(AccountCredit credit, FlatView flat) {
        BigDecimal balance = credit == null ? Money.ZERO : credit.getBalance();
        return new CreditView(credit == null ? null : credit.getId(),
                flat == null ? null : flat.id(), flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(), balance,
                credit == null ? null : credit.getUpdatedAt());
    }

    private void recordCreditAudit(Actor actor, UUID societyId, AccountCredit credit, BigDecimal applied,
            List<ReceiptAllocationView> lines) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("flatId", credit.getFlatId());
        after.put("creditId", credit.getId());
        after.put("allocatedAmount", applied.toPlainString());
        after.put("remainingBalance", credit.getBalance().toPlainString());
        after.put("invoices", lines.stream().map(a -> {
            Map<String, Object> mm = new LinkedHashMap<>();
            mm.put("invoiceId", a.invoiceId());
            mm.put("amount", a.amount().toPlainString());
            return mm;
        }).toList());
        String json;
        try {
            json = objectMapper.writeValueAsString(after);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("CREDIT_ALLOCATED")
                .targetType("AccountCredit")
                .targetId(credit.getId().toString())
                .afterSummary(json)
                .build());
    }

    private void recordAdjustmentAudit(Actor actor, UUID societyId, UUID flatId, PaymentLedgerEntry entry,
            BigDecimal creditBalance, String reason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("flatId", flatId);
        after.put("ledgerEntryId", entry.getId());
        after.put("invoiceId", entry.getInvoiceId());
        after.put("amount", entry.getAmount().toPlainString());
        after.put("reason", reason);
        after.put("creditBalance", creditBalance.toPlainString());
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("PAYMENT_ADJUSTED")
                .targetType(entry.getInvoiceId() == null ? "AccountCredit" : "Invoice")
                .targetId((entry.getInvoiceId() == null ? flatId : entry.getInvoiceId()).toString())
                .afterSummary(toJson(after))
                .build());
    }

    private void recordRefundAudit(Actor actor, UUID societyId, UUID flatId, PaymentLedgerEntry entry,
            BigDecimal refundedAmount, BigDecimal creditBalance, String reason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("flatId", flatId);
        after.put("ledgerEntryId", entry.getId());
        after.put("refundedAmount", refundedAmount.toPlainString());
        after.put("reason", reason);
        after.put("creditBalance", creditBalance.toPlainString());
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("PAYMENT_REFUNDED")
                .targetType("AccountCredit")
                .targetId(flatId.toString())
                .afterSummary(toJson(after))
                .build());
    }

    private String toJson(Map<String, Object> summary) {
        try {
            return objectMapper.writeValueAsString(summary);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }

    // ------------------------------------------------------------------ helpers

    private Map<UUID, PaymentMethod> methodsOf(UUID societyId, List<Receipt> rows) {
        Map<UUID, PaymentMethod> out = new HashMap<>();
        if (!rows.isEmpty()) {
            payments.findBySocietyIdAndReceiptIdIn(societyId, rows.stream().map(Receipt::getId).toList())
                    .forEach(p -> out.put(p.getReceiptId(), p.getMethod()));
        }
        return out;
    }

    private static ReceiptView view(Receipt r, PaymentMethod method, List<ReceiptAllocation> stored,
            Map<UUID, PayableInvoice> invoices, FlatView flat) {
        List<ReceiptAllocationView> parts = stored.stream()
                .map(a -> {
                    PayableInvoice inv = invoices.get(a.getInvoiceId());
                    YearMonth period = inv == null ? null : inv.billingPeriod();
                    return new ReceiptAllocationView(a.getInvoiceId(), period, a.getAmount());
                })
                .sorted(java.util.Comparator
                        .comparing(ReceiptAllocationView::billingPeriod,
                                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                        .thenComparing(v -> v.invoiceId().toString()))
                .toList();
        BigDecimal allocated = Money.sumLines(stored.stream().map(ReceiptAllocation::getAmount).toList());
        BigDecimal unallocated = r.getAmount().subtract(allocated).setScale(Money.SCALE);
        // The unallocated excess is credited to the flat's account in the same transaction (Req 9.5),
        // so creditedAmount == unallocatedAmount and allocated + credited == amount.
        return new ReceiptView(r.getId(), r.getFlatId(), flat == null ? null : flat.identifier(),
                flat == null ? null : flat.buildingName(), r.getExternalReference(), r.getAmount(), r.getReceivedOn(),
                method, PaymentVerification.MANUAL, r.getNotes(), parts, allocated, unallocated, unallocated,
                r.getRecordedByUserId(), r.getCreatedAt());
    }

    /** Which receipts the actor may see: the whole Society, or only the given flats. */
    private record ViewScope(boolean wholeSociety, Set<UUID> flatIds) {
    }

    /**
     * Arms isolation and requires DUES_VIEW. SOCIETY-scope roles (Society_Admin, Accountant) see the
     * whole Society; FLAT-scope roles (Owner, Tenant_Resident) see their actively associated flats;
     * an ASSIGNED-only grant (Auditor) sees nothing until an assignment model exists (fail closed).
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

    private void recordAudit(Actor actor, UUID societyId, Receipt receipt, PaymentMethod method, ReceiptView view) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("flatId", receipt.getFlatId());
        after.put("externalReference", receipt.getExternalReference());
        after.put("amount", receipt.getAmount().toPlainString());
        after.put("receivedOn", receipt.getReceivedOn().toString());
        after.put("method", method.code());
        after.put("verification", "manual");
        after.put("allocatedAmount", view.allocatedAmount().toPlainString());
        after.put("unallocatedAmount", view.unallocatedAmount().toPlainString());
        after.put("creditedAmount", view.creditedAmount().toPlainString());
        after.put("invoices", view.allocations().stream().map(a -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("invoiceId", a.invoiceId());
            m.put("amount", a.amount().toPlainString());
            return m;
        }).toList());
        String json;
        try {
            json = objectMapper.writeValueAsString(after);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("PAYMENT_RECORDED")
                .targetType("Receipt")
                .targetId(receipt.getId().toString())
                .afterSummary(json)
                .build());
    }
}
