package com.societix.payments.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.billing.api.InvoiceSettlementService;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PayableInvoice;
import com.societix.common.api.NotFoundException;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link PaymentServiceImpl} and {@link PaymentPaidAmountProvider} over stateful in-memory
 * repositories, a hand-written {@link InvoiceSettlementService} (so payments is tested against
 * billing's public API only), the REAL authorization service and Permission Matrix, and a
 * controllable actor/tenant. The receipt store enforces {@code ux_receipts_society_reference}
 * (case-insensitive) exactly as the database does.
 */
final class PaymentFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();
    static final LocalDate TODAY = LocalDate.of(2025, 6, 15);

    final Map<UUID, Receipt> receiptStore = new LinkedHashMap<>();
    final Map<UUID, Payment> paymentStore = new LinkedHashMap<>();
    final Map<UUID, ReceiptAllocation> allocationStore = new LinkedHashMap<>();
    final Map<UUID, AccountCredit> creditStore = new LinkedHashMap<>();
    final Map<UUID, CreditEntry> creditEntryStore = new LinkedHashMap<>();
    final Map<UUID, CreditAllocation> creditAllocationStore = new LinkedHashMap<>();
    final Map<UUID, PaymentLedgerEntry> ledgerStore = new LinkedHashMap<>();
    final Map<UUID, Inv> invoiceStore = new LinkedHashMap<>();
    final Map<UUID, FlatView> flats = new LinkedHashMap<>();
    final Map<UUID, UUID> flatSociety = new HashMap<>();
    final Map<UUID, Set<UUID>> residentFlats = new HashMap<>();
    final AuditService audit = mock(AuditService.class);
    final PaymentServiceImpl service;
    final PaymentPaidAmountProvider paidProvider;
    /** When true the duplicate pre-check sees nothing, so only the unique-index backstop stands. */
    boolean precheckBlind;
    /** Mimics the payment_ledger.seq IDENTITY: a strictly increasing insertion counter. */
    private long ledgerSeq;

    private Actor actor;

    /** An invoice as billing would hold it; status is mutable like the real column. */
    static final class Inv {
        final UUID id = UUID.randomUUID();
        final UUID societyId;
        final UUID flatId;
        final YearMonth period;
        final BigDecimal total;
        InvoiceStatus status = InvoiceStatus.ISSUED;

        Inv(UUID societyId, UUID flatId, YearMonth period, BigDecimal total) {
            this.societyId = societyId;
            this.flatId = flatId;
            this.period = period;
            this.total = total;
        }

        PayableInvoice view() {
            return new PayableInvoice(id, flatId, period, total, status);
        }
    }

    @SuppressWarnings("unchecked")
    PaymentFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };
        Clock clock = Clock.fixed(Instant.parse("2025-06-15T06:00:00Z"), ZoneOffset.UTC);

        ReceiptRepository receipts = mock(ReceiptRepository.class);
        lenient().when(receipts.existsByReference(any(), anyString())).thenAnswer(i -> !precheckBlind
                && receiptStore.values().stream().anyMatch(r -> sameRef(r, i.getArgument(0), i.getArgument(1))));
        lenient().when(receipts.saveAndFlush(any(Receipt.class))).thenAnswer(i -> {
            Receipt r = i.getArgument(0);
            if (receiptStore.values().stream().anyMatch(x -> sameRef(x, r.getSocietyId(), r.getExternalReference()))) {
                throw new DataIntegrityViolationException("ux_receipts_society_reference");
            }
            receiptStore.put(r.getId(), r);
            return r;
        });
        lenient().when(receipts.findBySocietyIdAndId(any(), any())).thenAnswer(i ->
                Optional.ofNullable(receiptStore.get((UUID) i.getArgument(1)))
                        .filter(r -> r.getSocietyId().equals(i.getArgument(0))));
        lenient().when(receipts.findBySocietyIdAndReceivedOnBetween(any(), any(), any(), any(Pageable.class)))
                .thenAnswer(i -> page(i.getArgument(3), r -> r.getSocietyId().equals(i.getArgument(0))
                        && inRange(r, i.getArgument(1), i.getArgument(2))));
        lenient().when(receipts.findBySocietyIdAndFlatIdInAndReceivedOnBetween(any(), any(), any(), any(),
                any(Pageable.class))).thenAnswer(i -> page(i.getArgument(4),
                        r -> r.getSocietyId().equals(i.getArgument(0))
                                && ((Collection<UUID>) i.getArgument(1)).contains(r.getFlatId())
                                && inRange(r, i.getArgument(2), i.getArgument(3))));

        PaymentRepository payments = mock(PaymentRepository.class);
        lenient().when(payments.save(any(Payment.class))).thenAnswer(i -> {
            Payment p = i.getArgument(0);
            paymentStore.put(p.getId(), p);
            return p;
        });
        lenient().when(payments.findBySocietyIdAndReceiptIdIn(any(), any())).thenAnswer(i ->
                paymentStore.values().stream().filter(p -> p.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(p.getReceiptId())).toList());

        ReceiptAllocationRepository allocations = mock(ReceiptAllocationRepository.class);
        lenient().when(allocations.saveAllAndFlush(any())).thenAnswer(i -> {
            List<ReceiptAllocation> batch = new ArrayList<>();
            ((Iterable<ReceiptAllocation>) i.getArgument(0)).forEach(batch::add);
            batch.forEach(a -> allocationStore.put(a.getId(), a));
            return batch;
        });
        lenient().when(allocations.findBySocietyIdAndReceiptIdIn(any(), any())).thenAnswer(i ->
                allocationStore.values().stream().filter(a -> a.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(a.getReceiptId())).toList());
        lenient().when(allocations.sumByInvoice(any(), any())).thenAnswer(i -> totals(i.getArgument(0),
                a -> ((Collection<UUID>) i.getArgument(1)).contains(a.getInvoiceId()), null));
        lenient().when(allocations.sumByFlat(any(), any())).thenAnswer(i -> totals(i.getArgument(0),
                a -> true, (Collection<UUID>) i.getArgument(1)));

        AccountCreditRepository credits = mock(AccountCreditRepository.class);
        lenient().when(credits.saveAndFlush(any(AccountCredit.class))).thenAnswer(i -> {
            AccountCredit c = i.getArgument(0);
            creditStore.put(c.getId(), c);
            return c;
        });
        lenient().when(credits.findBySocietyIdAndFlatId(any(), any())).thenAnswer(i ->
                creditStore.values().stream().filter(c -> c.getSocietyId().equals(i.getArgument(0))
                        && c.getFlatId().equals(i.getArgument(1))).findFirst());
        lenient().when(credits.lockBySocietyIdAndFlatId(any(), any())).thenAnswer(i ->
                creditStore.values().stream().filter(c -> c.getSocietyId().equals(i.getArgument(0))
                        && c.getFlatId().equals(i.getArgument(1))).findFirst());
        lenient().when(credits.findBySocietyIdAndFlatIdIn(any(), any())).thenAnswer(i ->
                creditStore.values().stream().filter(c -> c.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(c.getFlatId())).toList());
        lenient().when(credits.findAll()).thenAnswer(i -> List.copyOf(creditStore.values()));

        CreditEntryRepository creditEntries = mock(CreditEntryRepository.class);
        lenient().when(creditEntries.save(any(CreditEntry.class))).thenAnswer(i -> {
            CreditEntry e = i.getArgument(0);
            creditEntryStore.put(e.getId(), e);
            return e;
        });

        CreditAllocationRepository creditAllocations = mock(CreditAllocationRepository.class);
        lenient().when(creditAllocations.saveAllAndFlush(any())).thenAnswer(i -> {
            List<CreditAllocation> batch = new ArrayList<>();
            ((Iterable<CreditAllocation>) i.getArgument(0)).forEach(batch::add);
            batch.forEach(a -> creditAllocationStore.put(a.getId(), a));
            return batch;
        });
        lenient().when(creditAllocations.findBySocietyIdAndAccountCreditIdIn(any(), any())).thenAnswer(i ->
                creditAllocationStore.values().stream().filter(a -> a.getSocietyId().equals(i.getArgument(0))
                        && ((Collection<UUID>) i.getArgument(1)).contains(a.getAccountCreditId())).toList());
        lenient().when(creditAllocations.sumByInvoice(any(), any())).thenAnswer(i -> creditTotals(
                i.getArgument(0), a -> ((Collection<UUID>) i.getArgument(1)).contains(a.getInvoiceId())));
        lenient().when(creditAllocations.sumAllByInvoice(any())).thenAnswer(i -> creditTotals(
                i.getArgument(0), a -> true));

        PaymentLedgerEntryRepository ledger = mock(PaymentLedgerEntryRepository.class);
        lenient().when(ledger.save(any(PaymentLedgerEntry.class))).thenAnswer(i -> {
            PaymentLedgerEntry e = i.getArgument(0);
            // Mimic the DB seq IDENTITY: a gap-free, strictly increasing insertion order.
            e.assignSeq(++ledgerSeq);
            ledgerStore.put(e.getId(), e);
            return e;
        });
        lenient().when(ledger.findBySocietyIdAndFlatIdInAndCreatedAtBetweenOrderBySeqAsc(
                any(), any(), any(), any())).thenAnswer(i -> ledgerStore.values().stream()
                        .filter(e -> e.getSocietyId().equals(i.getArgument(0))
                                && ((Collection<UUID>) i.getArgument(1)).contains(e.getFlatId())
                                && !e.getCreatedAt().isBefore(i.getArgument(2))
                                && !e.getCreatedAt().isAfter(i.getArgument(3)))
                        .sorted(Comparator.comparing(PaymentLedgerEntry::getSeq))
                        .toList());
        lenient().when(ledger.sumAdjustmentsByInvoice(any(), any())).thenAnswer(i -> adjustmentTotals(
                i.getArgument(0), e -> e.getInvoiceId() != null
                        && ((Collection<UUID>) i.getArgument(1)).contains(e.getInvoiceId())));
        lenient().when(ledger.sumAllAdjustmentsByInvoice(any())).thenAnswer(i -> adjustmentTotals(
                i.getArgument(0), e -> e.getInvoiceId() != null));

        InvoiceSettlementService settlement = new InvoiceSettlementService() {
            @Override
            public List<PayableInvoice> findInvoices(Collection<UUID> ids) {
                return select(inv -> ids.contains(inv.id));
            }

            @Override
            public List<PayableInvoice> lockInvoices(Collection<UUID> ids) {
                return select(inv -> ids.contains(inv.id));
            }

            @Override
            public List<PayableInvoice> lockOpenInvoicesOfFlat(UUID flatId) {
                return select(inv -> inv.flatId.equals(flatId)
                        && (inv.status == InvoiceStatus.ISSUED || inv.status == InvoiceStatus.PARTIALLY_PAID));
            }

            @Override
            public void updateStatus(UUID invoiceId, InvoiceStatus status) {
                Inv inv = invoiceStore.get(invoiceId);
                if (inv == null || !inv.societyId.equals(actor.societyId().orElseThrow())) {
                    throw new NotFoundException("not found");
                }
                inv.status = status;
            }

            private List<PayableInvoice> select(Predicate<Inv> filter) {
                UUID society = actor.societyId().orElseThrow();
                return invoiceStore.values().stream()
                        .filter(inv -> inv.societyId.equals(society) && filter.test(inv))
                        .sorted(Comparator.comparing((Inv inv) -> inv.period).thenComparing(inv -> inv.id.toString()))
                        .map(Inv::view).toList();
            }
        };

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.findFlat(any())).thenAnswer(i -> Optional.ofNullable(flats.get((UUID) i.getArgument(0)))
                .filter(f -> flatSociety.get(f.id()).equals(actor.societyId().orElseThrow())));
        ResidentAudience audience = mock(ResidentAudience.class);
        lenient().when(audience.activeFlatIdsOf(any())).thenAnswer(i ->
                residentFlats.getOrDefault((UUID) i.getArgument(0), Set.of()));

        service = new PaymentServiceImpl(receipts, payments, allocations, credits, creditEntries, creditAllocations,
                ledger, settlement, properties, audience, scope, tenant, current, new AuthorizationServiceImpl(),
                audit, new ObjectMapper(), clock);
        paidProvider = new PaymentPaidAmountProvider(allocations, creditAllocations, ledger, settlement);
    }

    private static boolean sameRef(Receipt r, UUID society, String reference) {
        return r.getSocietyId().equals(society) && r.getExternalReference().equalsIgnoreCase(reference);
    }

    private static boolean inRange(Receipt r, LocalDate from, LocalDate to) {
        return !r.getReceivedOn().isBefore(from) && !r.getReceivedOn().isAfter(to);
    }

    private List<InvoiceAllocatedTotal> totals(UUID society, Predicate<ReceiptAllocation> filter,
                                               Collection<UUID> flatFilter) {
        Map<String, BigDecimal> sums = new LinkedHashMap<>();
        Map<String, UUID[]> keys = new HashMap<>();
        for (ReceiptAllocation a : allocationStore.values()) {
            Receipt r = receiptStore.get(a.getReceiptId());
            if (!a.getSocietyId().equals(society) || !filter.test(a)
                    || (flatFilter != null && !flatFilter.contains(r.getFlatId()))) {
                continue;
            }
            String key = a.getInvoiceId() + "|" + r.getFlatId();
            keys.put(key, new UUID[] {a.getInvoiceId(), r.getFlatId()});
            sums.merge(key, a.getAmount(), BigDecimal::add);
        }
        return sums.entrySet().stream()
                .map(e -> new InvoiceAllocatedTotal(keys.get(e.getKey())[0], keys.get(e.getKey())[1], e.getValue()))
                .toList();
    }

    private List<InvoiceCreditTotal> creditTotals(UUID society, Predicate<CreditAllocation> filter) {
        Map<UUID, BigDecimal> sums = new LinkedHashMap<>();
        for (CreditAllocation a : creditAllocationStore.values()) {
            if (!a.getSocietyId().equals(society) || !filter.test(a)) {
                continue;
            }
            sums.merge(a.getInvoiceId(), a.getAmount(), BigDecimal::add);
        }
        return sums.entrySet().stream().map(e -> new InvoiceCreditTotal(e.getKey(), e.getValue())).toList();
    }

    private List<InvoiceCreditTotal> adjustmentTotals(UUID society, Predicate<PaymentLedgerEntry> filter) {
        Map<UUID, BigDecimal> sums = new LinkedHashMap<>();
        for (PaymentLedgerEntry e : ledgerStore.values()) {
            if (!e.getSocietyId().equals(society) || e.getEntryType() != LedgerEntryType.ADJUSTMENT
                    || !filter.test(e)) {
                continue;
            }
            sums.merge(e.getInvoiceId(), e.getAmount(), BigDecimal::add);
        }
        return sums.entrySet().stream().map(e -> new InvoiceCreditTotal(e.getKey(), e.getValue())).toList();
    }

    private PageImpl<Receipt> page(Pageable pageable, Predicate<Receipt> filter) {
        List<Receipt> rows = receiptStore.values().stream().filter(filter)
                .sorted(Comparator.comparing(Receipt::getReceivedOn).reversed()
                        .thenComparing(Comparator.comparing(Receipt::getCreatedAt).reversed())
                        .thenComparing(r -> r.getId().toString()))
                .toList();
        int from = (int) Math.min(pageable.getOffset(), rows.size());
        int to = Math.min(from + pageable.getPageSize(), rows.size());
        return new PageImpl<>(rows.subList(from, to), pageable, rows.size());
    }

    Actor actor() {
        return actor;
    }

    PaymentFixture actingAs(MembershipRole role) {
        return actingAs(role, SOCIETY_A);
    }

    PaymentFixture actingAs(MembershipRole role, UUID society) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    FlatView flat(UUID society, String identifier) {
        FlatView f = new FlatView(UUID.randomUUID(), UUID.randomUUID(), "Tower A", identifier, 1, null);
        flats.put(f.id(), f);
        flatSociety.put(f.id(), society);
        return f;
    }

    Inv invoice(FlatView flat, YearMonth period, String total) {
        Inv inv = new Inv(flatSociety.get(flat.id()), flat.id(), period, new BigDecimal(total));
        invoiceStore.put(inv.id, inv);
        return inv;
    }

    /** Makes the current actor an active resident of {@code flatIds}. */
    void residentOf(UUID... flatIds) {
        residentFlats.put(actor.userId(), Set.of(flatIds));
    }

    /** Sum of stored receipt allocations of an invoice. */
    BigDecimal allocated(Inv inv) {
        return allocationStore.values().stream().filter(a -> a.getInvoiceId().equals(inv.id))
                .map(ReceiptAllocation::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Sum of stored credit allocations of an invoice. */
    BigDecimal creditAllocated(Inv inv) {
        return creditAllocationStore.values().stream().filter(a -> a.getInvoiceId().equals(inv.id))
                .map(CreditAllocation::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** The current unallocated credit balance of a flat (zero if no credit row exists). */
    BigDecimal creditBalance(UUID flatId) {
        return creditStore.values().stream().filter(c -> c.getFlatId().equals(flatId))
                .map(AccountCredit::getBalance).findFirst().orElse(BigDecimal.ZERO.setScale(2));
    }

    /** All ledger entries of a flat, oldest first (the stored statement). */
    List<PaymentLedgerEntry> ledgerOf(UUID flatId) {
        return ledgerStore.values().stream().filter(e -> e.getFlatId().equals(flatId))
                .sorted(Comparator.comparing(PaymentLedgerEntry::getSeq))
                .toList();
    }

    /** Ledger entries of a flat of one type. */
    List<PaymentLedgerEntry> ledgerOf(UUID flatId, LedgerEntryType type) {
        return ledgerOf(flatId).stream().filter(e -> e.getEntryType() == type).toList();
    }
}
