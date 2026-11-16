package com.societix.billing.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.beans.factory.ObjectProvider;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.billing.api.InvoiceStatus;
import com.societix.billing.api.PaidAmountProvider;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentAudience;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Builds a {@link CollectionStatusServiceImpl} over an in-memory invoice store, the REAL
 * authorization service and Permission Matrix, and a controllable actor/tenant. The repository's
 * aggregate queries are emulated faithfully: group by (flat, status), count, exact sum, filtered by
 * society (and period). Void filtering is left to the service, as in production.
 */
@SuppressWarnings("unchecked")
final class CollectionStatusFixture {

    static final UUID SOCIETY_A = UUID.randomUUID();
    static final UUID SOCIETY_B = UUID.randomUUID();

    final Map<UUID, Invoice> invoiceStore = new LinkedHashMap<>();
    final Map<UUID, FlatView> flats = new LinkedHashMap<>();
    final Map<UUID, UUID> flatSociety = new HashMap<>();
    final Map<UUID, Set<UUID>> residentFlats = new HashMap<>();
    /** Paid amounts reported by the stand-in payments module; null = no provider bean. */
    Map<UUID, BigDecimal> paid;
    /** Arguments of the last provider call. */
    UUID lastPaidSociety;
    YearMonth lastPaidPeriod;
    Set<UUID> lastPaidFlats;
    final CollectionStatusServiceImpl service;

    private Actor actor;

    CollectionStatusFixture(MembershipRole role) {
        actingAs(role);
        TenantContext tenant = mock(TenantContext.class);
        lenient().when(tenant.currentSocietyId()).thenAnswer(i -> actor.societyId().orElseThrow());
        CurrentActor current = () -> actor;
        TenantDataScope scope = () -> { };

        InvoiceRepository invoices = mock(InvoiceRepository.class);
        lenient().when(invoices.sumTotalsByFlatAndStatus(any())).thenAnswer(i ->
                aggregate(inv -> inv.getSocietyId().equals(i.getArgument(0))));
        lenient().when(invoices.sumTotalsByFlatAndStatusForPeriod(any(), anyString())).thenAnswer(i ->
                aggregate(inv -> inv.getSocietyId().equals(i.getArgument(0))
                        && inv.getBillingPeriod().toString().equals(i.getArgument(1))));

        PropertyStructureService properties = mock(PropertyStructureService.class);
        lenient().when(properties.listAllFlats()).thenAnswer(i -> flats.values().stream()
                .filter(f -> flatSociety.get(f.id()).equals(actor.societyId().orElseThrow())).toList());
        lenient().when(properties.findFlat(any())).thenAnswer(i -> Optional.ofNullable(flats.get((UUID) i.getArgument(0)))
                .filter(f -> flatSociety.get(f.id()).equals(actor.societyId().orElseThrow())));

        ResidentAudience audience = mock(ResidentAudience.class);
        lenient().when(audience.activeFlatIdsOf(any())).thenAnswer(i ->
                residentFlats.getOrDefault((UUID) i.getArgument(0), Set.of()));

        PaidAmountProvider provider = (societyId, period, flatIds) -> {
            lastPaidSociety = societyId;
            lastPaidPeriod = period;
            lastPaidFlats = flatIds;
            return paid;
        };
        ObjectProvider<PaidAmountProvider> providers = mock(ObjectProvider.class);
        lenient().when(providers.getIfAvailable()).thenAnswer(i -> paid == null ? null : provider);

        service = new CollectionStatusServiceImpl(invoices, properties, audience, providers, scope, tenant, current,
                new AuthorizationServiceImpl());
    }

    private List<FlatInvoiceTotal> aggregate(Predicate<Invoice> filter) {
        Map<String, FlatInvoiceTotal> groups = new LinkedHashMap<>();
        for (Invoice inv : invoiceStore.values()) {
            if (!filter.test(inv)) {
                continue;
            }
            String status = inv.getStatus().code();
            groups.merge(inv.getFlatId() + "|" + status,
                    new FlatInvoiceTotal(inv.getFlatId(), status, 1L, inv.getTotal()),
                    (a, b) -> new FlatInvoiceTotal(a.flatId(), a.status(), a.invoiceCount() + b.invoiceCount(),
                            a.total().add(b.total())));
        }
        return new ArrayList<>(groups.values());
    }

    Actor actor() {
        return actor;
    }

    CollectionStatusFixture actingAs(MembershipRole role) {
        return actingAs(role, SOCIETY_A);
    }

    CollectionStatusFixture actingAs(MembershipRole role, UUID society) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(society), Set.of(), false);
        return this;
    }

    FlatView flat(UUID society, String building, String identifier) {
        FlatView f = new FlatView(UUID.randomUUID(), UUID.randomUUID(), building, identifier, 1, null);
        flats.put(f.id(), f);
        flatSociety.put(f.id(), society);
        return f;
    }

    Invoice invoice(FlatView flat, YearMonth period, String total) {
        Invoice inv = new Invoice(flatSociety.get(flat.id()), flat.id(), period, new BigDecimal(total), "{}",
                UUID.randomUUID(), OffsetDateTime.of(2025, 6, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        invoiceStore.put(inv.getId(), inv);
        return inv;
    }

    /** Sets the stored status, as the payments/void flows will (the entity exposes no mutator yet). */
    static void setStatus(Invoice inv, InvoiceStatus status) {
        try {
            Field f = Invoice.class.getDeclaredField("status");
            f.setAccessible(true);
            f.set(inv, status.code());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    void residentOf(UUID... flatIds) {
        residentFlats.put(actor.userId(), Set.of(flatIds));
    }
}
