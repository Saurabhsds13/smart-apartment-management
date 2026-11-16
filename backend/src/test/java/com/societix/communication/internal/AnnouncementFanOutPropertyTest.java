package com.societix.communication.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.societix.communication.api.AnnouncementTargetType;
import com.societix.communication.api.AnnouncementView;
import com.societix.identity.api.MembershipRole;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property-based test for announcement notification fan-out (task 19.2; design.md Correctness
 * Property 15; Req 6.1, 6.3).
 *
 * <p><strong>Feature: societix-platform, Property 15: Announcement notification fan-out</strong> -
 * for all generated topologies (societies A and B, 1-3 buildings each, 1-4 flats per building,
 * 0-3 residents per flat drawn from fresh users or a shared pool, so the same user may live in
 * several flats, across buildings, and in both societies) and every target scope of society A
 * (whole society, one building, one flat), publishing as a Society_Admin of A creates exactly one
 * in-application notification for each distinct active resident within the target scope, none for
 * anyone outside it (including society B), and every notification carries society A and the
 * published announcement's id.
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class AnnouncementFanOutPropertyTest {

    /** Size of the shared user pool; resident index {@code -1} means a fresh, unshared user. */
    private static final int POOL = 6;

    /**
     * A generated scenario.
     *
     * @param societyA   buildings of A, each a list of flats, each a list of resident indices
     * @param societyB   same shape for society B
     * @param target     what to target in A
     * @param pickBuilding selects the targeted building (modulo the building count)
     * @param pickFlat   selects the targeted flat within that building (modulo its flat count)
     */
    record Scenario(List<List<List<Integer>>> societyA, List<List<List<Integer>>> societyB,
                    AnnouncementTargetType target, int pickBuilding, int pickFlat) {
    }

    /**
     * <strong>Validates: Requirements 6.1, 6.3</strong>
     */
    @Property(tries = 200)
    void oneNotificationPerTargetedResidentAndNoneForOthers(@ForAll("scenarios") Scenario s) {
        AnnouncementFixture fx = new AnnouncementFixture(MembershipRole.SOCIETY_ADMIN);
        List<UUID> pool = new ArrayList<>();
        for (int i = 0; i < POOL; i++) {
            pool.add(UUID.randomUUID());
        }

        // building index -> flat index -> (flat id, residents)
        List<List<UUID>> flatsA = populate(fx, AnnouncementFixture.SOCIETY_A, s.societyA(), pool);
        populate(fx, AnnouncementFixture.SOCIETY_B, s.societyB(), pool);
        List<UUID> buildingsA = fx.buildings.entrySet().stream()
                .filter(e -> e.getValue().equals(AnnouncementFixture.SOCIETY_A))
                .map(java.util.Map.Entry::getKey).toList();

        UUID targetId;
        List<UUID> targetedFlats;
        int b = s.pickBuilding() % buildingsA.size();
        switch (s.target()) {
            case SOCIETY -> {
                targetId = null;
                targetedFlats = flatsA.stream().flatMap(List::stream).toList();
            }
            case BUILDING -> {
                targetId = buildingsA.get(b);
                targetedFlats = flatsA.get(b);
            }
            default -> {
                List<UUID> inBuilding = flatsA.get(b);
                targetId = inBuilding.get(s.pickFlat() % inBuilding.size());
                targetedFlats = List.of(targetId);
            }
        }
        Set<UUID> expected = new LinkedHashSet<>();
        for (UUID flat : targetedFlats) {
            expected.addAll(fx.occupants.getOrDefault(flat, Set.of()));
        }

        fx.actingAs(MembershipRole.SOCIETY_ADMIN, UUID.randomUUID(), AnnouncementFixture.SOCIETY_A);
        AnnouncementView published = fx.service.publish("Water outage", "Tank cleaning on Sunday.",
                s.target(), targetId);

        assertThat(fx.recipients())
                .as("exactly one notification per distinct targeted resident, none for others (%s)", s)
                .containsExactlyInAnyOrderElementsOf(expected);
        assertThat(fx.sent).allSatisfy(n -> {
            assertThat(n.societyId()).isEqualTo(AnnouncementFixture.SOCIETY_A);
            assertThat(n.payload().data()).containsEntry("announcementId", published.id().toString());
        });
        assertThat(fx.store).containsKey(published.id());
        assertThat(fx.store.get(published.id()).getSocietyId()).isEqualTo(AnnouncementFixture.SOCIETY_A);
    }

    /** Creates the buildings, flats and residents of one society; returns flat ids per building. */
    private static List<List<UUID>> populate(AnnouncementFixture fx, UUID society,
                                             List<List<List<Integer>>> shape, List<UUID> pool) {
        List<List<UUID>> out = new ArrayList<>();
        for (List<List<Integer>> buildingShape : shape) {
            UUID building = fx.building(society);
            List<UUID> flats = new ArrayList<>();
            for (List<Integer> residents : buildingShape) {
                UUID flat = fx.flat(building);
                for (int r : residents) {
                    if (r < 0) {
                        fx.resident(flat);
                    } else {
                        fx.resident(flat, pool.get(r));
                    }
                }
                flats.add(flat);
            }
            out.add(flats);
        }
        return out;
    }

    @Provide
    Arbitrary<Scenario> scenarios() {
        Arbitrary<List<Integer>> flat = Arbitraries.integers().between(-1, POOL - 1).list().ofMaxSize(3);
        Arbitrary<List<List<Integer>>> building = flat.list().ofMinSize(1).ofMaxSize(4);
        Arbitrary<List<List<List<Integer>>>> society = building.list().ofMinSize(1).ofMaxSize(3);
        return Combinators.combine(
                        society,
                        society,
                        Arbitraries.of(AnnouncementTargetType.class),
                        Arbitraries.integers().between(0, 11),
                        Arbitraries.integers().between(0, 11))
                .as(Scenario::new);
    }
}
