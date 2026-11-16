package com.societix.billing.internal;

import static com.societix.billing.internal.CollectionStatusFixture.SOCIETY_A;
import static com.societix.billing.internal.CollectionStatusFixture.SOCIETY_B;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.authorization.api.AuthorizationException;
import com.societix.billing.api.CollectionState;
import com.societix.billing.api.CollectionStatusView;
import com.societix.billing.api.FlatCollectionStatus;
import com.societix.billing.api.InvoiceStatus;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.societyproperty.api.FlatView;

/** Unit tests for the per-flat collection-status read model (task 24.1; Req 8.12). */
class CollectionStatusServiceImplTest {

    private static final YearMonth APRIL = YearMonth.of(2025, 4);
    private static final YearMonth MAY = YearMonth.of(2025, 5);

    private final CollectionStatusFixture fx = new CollectionStatusFixture(MembershipRole.ACCOUNTANT);

    private static BigDecimal m(String s) {
        return new BigDecimal(s);
    }

    private static FlatCollectionStatus row(CollectionStatusView v, FlatView f) {
        return v.flats().content().stream().filter(r -> r.flatId().equals(f.id())).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("invoiced sums are exact per flat and per society; no provider means zero paid")
    void exactSumsWithoutPayments() {
        FlatView a = fx.flat(SOCIETY_A, "Tower A", "A-101");
        FlatView b = fx.flat(SOCIETY_A, "Tower A", "A-102");
        fx.invoice(a, APRIL, "1000.10");
        fx.invoice(a, MAY, "2000.25");
        fx.invoice(b, APRIL, "0.01");

        CollectionStatusView all = fx.service.collectionStatus(null, null, 0, 20);

        assertThat(all.billingPeriod()).isNull();
        FlatCollectionStatus ra = row(all, a);
        assertThat(ra.invoiced()).isEqualTo(m("3000.35"));
        assertThat(ra.paid()).isEqualTo(m("0.00"));
        assertThat(ra.outstanding()).isEqualTo(m("3000.35"));
        assertThat(ra.invoiceCount()).isEqualTo(2);
        assertThat(ra.status()).isEqualTo(CollectionState.UNPAID);
        assertThat(ra.flatIdentifier()).isEqualTo("A-101");
        assertThat(ra.buildingName()).isEqualTo("Tower A");
        assertThat(all.totalInvoiced()).isEqualTo(m("3000.36"));
        assertThat(all.totalPaid()).isEqualTo(m("0.00"));
        assertThat(all.totalOutstanding()).isEqualTo(m("3000.36"));

        CollectionStatusView april = fx.service.collectionStatus(APRIL, null, 0, 20);
        assertThat(april.billingPeriod()).isEqualTo("2025-04");
        assertThat(row(april, a).invoiced()).isEqualTo(m("1000.10"));
        assertThat(april.totalInvoiced()).isEqualTo(m("1000.11"));
    }

    @Test
    @DisplayName("void invoices are excluded from invoiced and from the invoice count")
    void voidExcluded() {
        FlatView a = fx.flat(SOCIETY_A, "Tower A", "A-101");
        fx.invoice(a, APRIL, "500.00");
        CollectionStatusFixture.setStatus(fx.invoice(a, MAY, "700.00"), InvoiceStatus.VOID);
        CollectionStatusFixture.setStatus(fx.invoice(fx.flat(SOCIETY_A, "Tower A", "A-102"), MAY, "9.99"),
                InvoiceStatus.VOID);

        CollectionStatusView v = fx.service.collectionStatus(null, null, 0, 20);

        assertThat(row(v, a).invoiced()).isEqualTo(m("500.00"));
        assertThat(row(v, a).invoiceCount()).isEqualTo(1);
        assertThat(v.totalInvoiced()).isEqualTo(m("500.00"));
        FlatCollectionStatus onlyVoid = v.flats().content().stream()
                .filter(r -> r.flatIdentifier().equals("A-102")).findFirst().orElseThrow();
        assertThat(onlyVoid.invoiceCount()).isZero();
        assertThat(onlyVoid.status()).isEqualTo(CollectionState.NOT_BILLED);
    }

    @Test
    @DisplayName("flats without invoices appear as zero rows; rows are ordered by building then flat")
    void zeroRowsAndOrder() {
        FlatView b2 = fx.flat(SOCIETY_A, "Tower B", "B-1");
        FlatView a2 = fx.flat(SOCIETY_A, "Tower A", "A-2");
        FlatView a1 = fx.flat(SOCIETY_A, "Tower A", "A-1");
        fx.invoice(a2, APRIL, "10.00");

        CollectionStatusView v = fx.service.collectionStatus(APRIL, null, 0, 20);

        assertThat(v.flatCount()).isEqualTo(3);
        assertThat(v.flats().content()).extracting(FlatCollectionStatus::flatId)
                .containsExactly(a1.id(), a2.id(), b2.id());
        FlatCollectionStatus zero = row(v, b2);
        assertThat(zero.invoiced()).isEqualTo(m("0.00"));
        assertThat(zero.paid()).isEqualTo(m("0.00"));
        assertThat(zero.outstanding()).isEqualTo(m("0.00"));
        assertThat(zero.status()).isEqualTo(CollectionState.NOT_BILLED);
    }

    @Test
    @DisplayName("paid amounts from the provider reduce outstanding; labels follow the figures")
    void paidFromProvider() {
        FlatView a = fx.flat(SOCIETY_A, "Tower A", "A-101");
        FlatView b = fx.flat(SOCIETY_A, "Tower A", "A-102");
        FlatView c = fx.flat(SOCIETY_A, "Tower A", "A-103");
        fx.invoice(a, APRIL, "1000.00");
        fx.invoice(b, APRIL, "800.50");
        fx.invoice(c, APRIL, "0.00");
        fx.paid = Map.of(a.id(), m("250.25"), b.id(), m("800.5"));

        CollectionStatusView v = fx.service.collectionStatus(APRIL, null, 0, 20);

        assertThat(fx.lastPaidSociety).isEqualTo(SOCIETY_A);
        assertThat(fx.lastPaidPeriod).isEqualTo(APRIL);
        assertThat(fx.lastPaidFlats).containsExactlyInAnyOrder(a.id(), b.id(), c.id());
        assertThat(row(v, a).outstanding()).isEqualTo(m("749.75"));
        assertThat(row(v, a).status()).isEqualTo(CollectionState.PARTIALLY_PAID);
        assertThat(row(v, b).paid()).isEqualTo(m("800.50"));
        assertThat(row(v, b).outstanding()).isEqualTo(m("0.00"));
        assertThat(row(v, b).status()).isEqualTo(CollectionState.PAID);
        assertThat(row(v, c).status()).isEqualTo(CollectionState.PAID);
        assertThat(v.totalInvoiced()).isEqualTo(m("1800.50"));
        assertThat(v.totalPaid()).isEqualTo(m("1050.75"));
        assertThat(v.totalOutstanding()).isEqualTo(m("749.75"));
        assertThat(v.totalPaid().add(v.totalOutstanding())).isEqualTo(v.totalInvoiced());
    }

    @Test
    @DisplayName("an invalid provider amount is rejected rather than silently rounded")
    void invalidProviderAmount() {
        FlatView a = fx.flat(SOCIETY_A, "Tower A", "A-101");
        fx.invoice(a, APRIL, "10.00");
        fx.paid = Map.of(a.id(), m("1.005"));
        assertThatThrownBy(() -> fx.service.collectionStatus(APRIL, null, 0, 20))
                .isInstanceOf(IllegalStateException.class);
        fx.paid = Map.of(a.id(), m("-1.00"));
        assertThatThrownBy(() -> fx.service.collectionStatus(APRIL, null, 0, 20))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("another society's flats and invoices are never visible or counted")
    void tenantIsolation() {
        FlatView a = fx.flat(SOCIETY_A, "Tower A", "A-101");
        FlatView x = fx.flat(SOCIETY_B, "Tower X", "X-1");
        fx.invoice(a, APRIL, "100.00");
        fx.invoice(x, APRIL, "999.00");

        CollectionStatusView v = fx.service.collectionStatus(APRIL, null, 0, 20);
        assertThat(v.flats().content()).extracting(FlatCollectionStatus::flatId).containsExactly(a.id());
        assertThat(v.totalInvoiced()).isEqualTo(m("100.00"));

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, SOCIETY_B);
        CollectionStatusView vb = fx.service.collectionStatus(APRIL, null, 0, 20);
        assertThat(vb.flats().content()).extracting(FlatCollectionStatus::flatId).containsExactly(x.id());
        assertThat(vb.totalInvoiced()).isEqualTo(m("999.00"));
    }

    @Test
    @DisplayName("residents see only their actively associated flats, and their own totals")
    void residentScoping() {
        FlatView mine = fx.flat(SOCIETY_A, "Tower A", "A-101");
        FlatView other = fx.flat(SOCIETY_A, "Tower A", "A-102");
        fx.invoice(mine, APRIL, "100.00");
        fx.invoice(other, APRIL, "200.00");

        for (MembershipRole role : List.of(MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT)) {
            fx.actingAs(role);
            fx.residentOf(mine.id());
            CollectionStatusView v = fx.service.collectionStatus(APRIL, null, 0, 20);
            assertThat(v.flats().content()).extracting(FlatCollectionStatus::flatId).containsExactly(mine.id());
            assertThat(v.flatCount()).isEqualTo(1);
            assertThat(v.totalInvoiced()).isEqualTo(m("100.00"));
        }

        fx.actingAs(MembershipRole.OWNER); // no association: nothing visible
        CollectionStatusView none = fx.service.collectionStatus(APRIL, null, 0, 20);
        assertThat(none.flats().content()).isEmpty();
        assertThat(none.totalInvoiced()).isEqualTo(m("0.00"));
    }

    @Test
    @DisplayName("roles without DUES_VIEW are denied; an ASSIGNED-only grant sees nothing")
    void permissionDenials() {
        fx.invoice(fx.flat(SOCIETY_A, "Tower A", "A-101"), APRIL, "100.00");
        for (MembershipRole role : List.of(MembershipRole.SECURITY_GUARD, MembershipRole.FACILITY_MANAGER,
                MembershipRole.MAINTENANCE_STAFF, MembershipRole.VENDOR)) {
            fx.actingAs(role);
            assertThatThrownBy(() -> fx.service.collectionStatus(APRIL, null, 0, 20))
                    .as(role.name()).isInstanceOf(AuthorizationException.class);
        }
        fx.actingAs(MembershipRole.AUDITOR);
        assertThat(fx.service.collectionStatus(APRIL, null, 0, 20).flats().content()).isEmpty();
    }

    @Test
    @DisplayName("the text filter and paging apply to rows; totals cover every visible flat")
    void filterAndPaging() {
        for (int i = 1; i <= 5; i++) {
            fx.invoice(fx.flat(SOCIETY_A, "Tower A", "A-10" + i), APRIL, "10.00");
        }
        fx.invoice(fx.flat(SOCIETY_A, "Tower B", "B-201"), APRIL, "20.00");

        CollectionStatusView page1 = fx.service.collectionStatus(APRIL, "a-10", 1, 2);
        assertThat(page1.flats().totalElements()).isEqualTo(5);
        assertThat(page1.flats().totalPages()).isEqualTo(3);
        assertThat(page1.flats().content()).extracting(FlatCollectionStatus::flatIdentifier)
                .containsExactly("A-103", "A-104");
        assertThat(page1.flatCount()).isEqualTo(6);
        assertThat(page1.totalInvoiced()).isEqualTo(m("70.00"));

        CollectionStatusView byBuilding = fx.service.collectionStatus(APRIL, "tower b", 0, 20);
        assertThat(byBuilding.flats().content()).extracting(FlatCollectionStatus::flatIdentifier)
                .containsExactly("B-201");
    }

    @Test
    @DisplayName("the controller rejects a malformed period")
    void controllerPeriodValidation() {
        assertThat(CollectionStatusController.parsePeriod(" 2025-04 ")).isEqualTo(APRIL);
        for (String bad : Set.of("2025-13", "2025-4", "April", "2025-04-01")) {
            assertThatThrownBy(() -> CollectionStatusController.parsePeriod(bad))
                    .as(bad).isInstanceOf(ValidationException.class);
        }
    }
}
