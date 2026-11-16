package com.societix.resident.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.resident.api.ResidentRelation;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property-based test for the single-active-tenant rule (task 16.2; design.md Correctness
 * Property 14; Req 5.6).
 *
 * <p><strong>Feature: societix-platform, Property 14: At most one active tenant association per
 * flat</strong> - for all sequences of resident operations over a few flats (add tenant with fresh
 * or repeat members, add owner, end a random active association), applied as a Society_Admin,
 * no flat ever has more than one active tenant association; adding a tenant is rejected exactly
 * when the flat already has an active tenant (or the person is already active there), a rejected
 * add leaves the store unchanged, and ended associations are retained as history.
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class SingleActiveTenantPropertyTest {

    enum Kind { ADD_TENANT, ADD_OWNER, END }

    /**
     * One generated operation.
     *
     * @param kind   what to do
     * @param flat   index of the target flat
     * @param member index into the member pool; {@code -1} means a fresh member
     * @param pick   selects which active association to end (modulo the active count)
     */
    record Op(Kind kind, int flat, int member, int pick) {
    }

    private static final int FLATS = 2;
    private static final int POOL = 4;

    /**
     * <strong>Validates: Requirements 5.6</strong>
     */
    @Property(tries = 200)
    void atMostOneActiveTenantPerFlat(@ForAll("ops") List<Op> ops) {
        ResidentFixture fx = new ResidentFixture(MembershipRole.SOCIETY_ADMIN);
        List<UUID> flats = new ArrayList<>();
        for (int i = 0; i < FLATS; i++) {
            flats.add(fx.flat());
        }
        List<UUID> pool = new ArrayList<>();
        for (int i = 0; i < POOL; i++) {
            pool.add(fx.member());
        }

        for (Op op : ops) {
            UUID flat = flats.get(op.flat());
            Map<UUID, Boolean> before = snapshot(fx);

            if (op.kind() == Kind.END) {
                List<ResidentAssociation> active = fx.store.values().stream()
                        .filter(a -> a.getFlatId().equals(flat) && a.isActive()).toList();
                if (!active.isEmpty()) {
                    ResidentAssociation target = active.get(op.pick() % active.size());
                    fx.service.endAssociation(flat, target.getId());
                    assertThat(fx.store.get(target.getId())).as("ended association retained").isNotNull();
                    assertThat(fx.store.get(target.getId()).getEndAt()).as("ended association has end time")
                            .isNotNull();
                }
            } else {
                ResidentRelation relation = op.kind() == Kind.ADD_TENANT
                        ? ResidentRelation.TENANT : ResidentRelation.OWNER;
                UUID user = op.member() < 0 ? fx.member() : pool.get(op.member());
                boolean userActiveHere = fx.store.values().stream().anyMatch(a -> a.isActive()
                        && a.getFlatId().equals(flat) && a.getUserId().equals(user));
                boolean tenantActive = fx.activeCount(flat, ResidentRelation.TENANT) > 0;
                boolean shouldReject = userActiveHere || (relation == ResidentRelation.TENANT && tenantActive);

                String rejectionCode = null;
                try {
                    fx.service.addResident(flat, user, relation, null);
                } catch (ValidationException rejected) {
                    rejectionCode = rejected.getFieldErrors().get(0).code();
                }
                assertThat(rejectionCode != null).as("rejected? op %s", op).isEqualTo(shouldReject);
                if (shouldReject) {
                    assertThat(rejectionCode).isEqualTo(userActiveHere ? "already-associated" : "active-tenant-exists");
                    assertThat(snapshot(fx)).as("rejected add leaves store unchanged").isEqualTo(before);
                } else {
                    assertThat(fx.store).as("successful add stores exactly one row").hasSize(before.size() + 1);
                }
            }

            assertThat(fx.store.keySet()).as("history retained: no rows removed").containsAll(before.keySet());
            before.forEach((id, wasActive) -> {
                if (!wasActive) {
                    assertThat(fx.store.get(id).isActive()).as("ended rows never reactivate").isFalse();
                }
            });
            for (UUID f : flats) {
                assertThat(fx.activeCount(f, ResidentRelation.TENANT))
                        .as("active tenants on flat after %s", op).isLessThanOrEqualTo(1);
            }
        }
    }

    /** id -> active flag, in insertion order. */
    private static Map<UUID, Boolean> snapshot(ResidentFixture fx) {
        Map<UUID, Boolean> out = new LinkedHashMap<>();
        fx.store.forEach((id, a) -> out.put(id, a.isActive()));
        return out;
    }

    @Provide
    Arbitrary<List<Op>> ops() {
        Arbitrary<Kind> kinds = Arbitraries.frequencyOf(
                net.jqwik.api.Tuple.of(5, Arbitraries.just(Kind.ADD_TENANT)),
                net.jqwik.api.Tuple.of(2, Arbitraries.just(Kind.ADD_OWNER)),
                net.jqwik.api.Tuple.of(3, Arbitraries.just(Kind.END)));
        return Combinators.combine(
                        kinds,
                        Arbitraries.integers().between(0, FLATS - 1),
                        Arbitraries.integers().between(-1, POOL - 1),
                        Arbitraries.integers().between(0, 9))
                .as(Op::new)
                .list().ofMinSize(1).ofMaxSize(30);
    }
}
