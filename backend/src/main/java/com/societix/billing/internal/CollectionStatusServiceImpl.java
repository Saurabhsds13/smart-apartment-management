package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.billing.api.CollectionState;
import com.societix.billing.api.CollectionStatusService;
import com.societix.billing.api.CollectionStatusView;
import com.societix.billing.api.FlatCollectionStatus;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PaidAmountProvider;
import com.societix.common.api.Money;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link CollectionStatusService} (task 24.1; Req 8.12, G3).
 *
 * <p>Order of operations: arm tenant isolation, resolve and authorize the actor ({@code DUES_VIEW}),
 * then read. The flat population comes from {@link PropertyStructureService#listAllFlats()} (tenant
 * scoped), so flats without invoices appear as zero rows. Invoiced amounts are aggregated in the
 * database per (flat, status) — invoices are never loaded one by one — and {@code void} rows are
 * dropped here, so a voided invoice never counts as invoiced. Paid amounts come from the optional
 * {@link PaidAmountProvider} SPI (implemented by the payments module); without one, paid is zero.
 *
 * <p>Arithmetic is exact at scale 2 ({@link Money#sumLines}); {@code outstanding = invoiced - paid},
 * floored at zero. Per the allocation rules (Req 9.5, 9.6) paid never exceeds invoiced, so the floor
 * only guards against a provider contract violation; overpayment is held as account credit by the
 * payments module, not shown as a negative balance here.
 */
@Service
class CollectionStatusServiceImpl implements CollectionStatusService {

    private static final Comparator<FlatView> FLAT_ORDER = Comparator
            .comparing((FlatView f) -> nullSafe(f.buildingName()), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(f -> nullSafe(f.identifier()), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(f -> f.id().toString());

    private final InvoiceRepository invoices;
    private final PropertyStructureService properties;
    private final ResidentAudience residents;
    private final ObjectProvider<PaidAmountProvider> paidAmounts;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;

    CollectionStatusServiceImpl(
            InvoiceRepository invoices,
            PropertyStructureService properties,
            ResidentAudience residents,
            ObjectProvider<PaidAmountProvider> paidAmounts,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization) {
        this.invoices = invoices;
        this.properties = properties;
        this.residents = residents;
        this.paidAmounts = paidAmounts;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
    }

    @Override
    @Transactional(readOnly = true)
    public CollectionStatusView collectionStatus(YearMonth period, String query, int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.DUES_VIEW);
        UUID societyId = tenantContext.currentSocietyId();
        int pageNo = PageQuery.normalizePage(page);
        int pageSize = PageQuery.clampSize(size);
        String periodText = period == null ? null : period.toString();

        // Visible flats: whole Society, or the caller's own flats (fail closed for anything else).
        List<FlatView> visible = new ArrayList<>(properties.listAllFlats());
        if (!seesWholeSociety(actor)) {
            Set<UUID> own = seesOwnFlats(actor) ? Set.copyOf(residents.activeFlatIdsOf(actor.userId())) : Set.of();
            visible.removeIf(f -> !own.contains(f.id()));
        }
        visible.sort(FLAT_ORDER);
        if (visible.isEmpty()) {
            return new CollectionStatusView(periodText, 0, Money.ZERO, Money.ZERO, Money.ZERO,
                    PageResponse.of(List.of(), pageNo, pageSize, 0));
        }

        // Invoiced: one aggregate query, void excluded.
        List<FlatInvoiceTotal> aggregates = periodText == null
                ? invoices.sumTotalsByFlatAndStatus(societyId)
                : invoices.sumTotalsByFlatAndStatusForPeriod(societyId, periodText);
        Map<UUID, List<BigDecimal>> invoicedParts = new HashMap<>();
        Map<UUID, Long> counts = new HashMap<>();
        for (FlatInvoiceTotal row : aggregates) {
            if (InvoiceStatus.VOID.code().equals(row.status())) {
                continue;
            }
            invoicedParts.computeIfAbsent(row.flatId(), k -> new ArrayList<>())
                    .add(row.total() == null ? Money.ZERO : row.total());
            counts.merge(row.flatId(), row.invoiceCount() == null ? 0L : row.invoiceCount(), Long::sum);
        }

        // Paid: from the payments module when present, otherwise zero.
        Set<UUID> visibleIds = new LinkedHashSet<>();
        visible.forEach(f -> visibleIds.add(f.id()));
        PaidAmountProvider provider = paidAmounts.getIfAvailable();
        Map<UUID, BigDecimal> paidByFlat = provider == null ? Map.of()
                : provider.paidByFlat(societyId, period, Set.copyOf(visibleIds));

        List<FlatCollectionStatus> rows = new ArrayList<>(visible.size());
        for (FlatView f : visible) {
            BigDecimal invoiced = Money.sumLines(invoicedParts.getOrDefault(f.id(), List.of()));
            BigDecimal paid = paid(paidByFlat == null ? null : paidByFlat.get(f.id()));
            BigDecimal outstanding = invoiced.subtract(paid).max(Money.ZERO).setScale(Money.SCALE);
            long count = counts.getOrDefault(f.id(), 0L);
            rows.add(new FlatCollectionStatus(f.id(), f.identifier(), f.buildingName(), invoiced, paid, outstanding,
                    count, CollectionState.of(count, paid.signum() > 0, outstanding.signum() > 0)));
        }

        BigDecimal totalInvoiced = Money.sumLines(rows.stream().map(FlatCollectionStatus::invoiced).toList());
        BigDecimal totalPaid = Money.sumLines(rows.stream().map(FlatCollectionStatus::paid).toList());
        BigDecimal totalOutstanding = Money.sumLines(rows.stream().map(FlatCollectionStatus::outstanding).toList());

        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<FlatCollectionStatus> filtered = q.isEmpty() ? rows : rows.stream()
                .filter(r -> nullSafe(r.flatIdentifier()).toLowerCase(Locale.ROOT).contains(q)
                        || nullSafe(r.buildingName()).toLowerCase(Locale.ROOT).contains(q))
                .toList();
        long from = Math.min((long) pageNo * pageSize, filtered.size());
        int to = (int) Math.min(from + pageSize, filtered.size());
        PageResponse<FlatCollectionStatus> pageOut =
                PageResponse.of(filtered.subList((int) from, to), pageNo, pageSize, filtered.size());

        return new CollectionStatusView(periodText, rows.size(), totalInvoiced, totalPaid, totalOutstanding, pageOut);
    }

    /** Validates a provider value: absent means zero; otherwise a non-negative whole paisa amount. */
    private static BigDecimal paid(BigDecimal value) {
        if (value == null) {
            return Money.ZERO;
        }
        if (value.signum() < 0 || !Money.isWholePaisa(value)) {
            throw new IllegalStateException("PaidAmountProvider returned an invalid amount: " + value);
        }
        return value.setScale(Money.SCALE);
    }

    private static boolean seesWholeSociety(Actor actor) {
        return actor.roles().stream().anyMatch(r ->
                PermissionMatrix.scopeFor(r, Permission.DUES_VIEW) == PermissionScope.SOCIETY);
    }

    private static boolean seesOwnFlats(Actor actor) {
        return actor.roles().stream().anyMatch(r ->
                PermissionMatrix.scopeFor(r, Permission.DUES_VIEW) == PermissionScope.FLAT);
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
