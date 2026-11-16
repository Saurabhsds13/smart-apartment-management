package com.societix.societyproperty.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property-based test for flat-identifier uniqueness (task 15.2; design.md Correctness
 * Property 13; Req 4.4).
 *
 * <p><strong>Feature: societix-platform, Property 13: Flat-identifier uniqueness within a
 * building</strong> - for all sequences of flat-creation attempts across buildings, using
 * identifiers that collide in different letter cases, the service never stores two flats with the
 * same identifier (case-insensitive) in one building; an attempt is rejected exactly when such a
 * flat already exists, and identical identifiers in different buildings are both accepted.
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class FlatIdentifierUniquenessPropertyTest {

    record Attempt(int building, String identifier) {
    }

    /**
     * <strong>Validates: Requirements 4.4</strong>
     */
    @Property(tries = 200)
    void atMostOneFlatPerIdentifierPerBuilding(@ForAll("attempts") List<Attempt> attempts) {
        PropertyFixture fx = new PropertyFixture(MembershipRole.SOCIETY_ADMIN);
        List<UUID> buildingIds = List.of(
                fx.service.createBuilding("Tower A", null).id(),
                fx.service.createBuilding("Tower B", null).id());

        Set<String> expected = new HashSet<>();
        for (Attempt a : attempts) {
            UUID building = buildingIds.get(a.building());
            String key = building + "|" + a.identifier().toLowerCase(Locale.ROOT);
            boolean shouldSucceed = !expected.contains(key);
            Set<UUID> before = new HashSet<>(fx.flatStore.keySet());
            boolean succeeded;
            try {
                fx.service.createFlat(building, a.identifier(), null, null);
                succeeded = true;
            } catch (ValidationException duplicate) {
                succeeded = false;
            }
            assertThat(succeeded).as("attempt %s", a).isEqualTo(shouldSucceed);
            if (succeeded) {
                assertThat(fx.flatStore).as("success adds exactly one flat").hasSize(before.size() + 1);
                assertThat(fx.flatStore.keySet()).containsAll(before);
            } else {
                assertThat(fx.flatStore.keySet()).as("rejected duplicate leaves store unchanged")
                        .isEqualTo(before);
            }
            expected.add(key);
        }

        Set<String> stored = new HashSet<>();
        fx.flatStore.values().forEach(f -> assertThat(
                stored.add(f.getBuildingId() + "|" + f.getIdentifier().toLowerCase(Locale.ROOT)))
                .as("no duplicate stored").isTrue());
        assertThat(stored).isEqualTo(expected);
    }

    @Provide
    Arbitrary<List<Attempt>> attempts() {
        Arbitrary<String> ids = Arbitraries.of("101", "102", "A-1", "a-1", "B-2", "b-2", "PH");
        return Combinators.combine(Arbitraries.integers().between(0, 1), ids)
                .as(Attempt::new)
                .list().ofMinSize(1).ofMaxSize(25);
    }
}
