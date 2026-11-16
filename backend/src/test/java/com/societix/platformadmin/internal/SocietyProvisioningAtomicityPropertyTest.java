package com.societix.platformadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.societix.common.api.ConflictException;
import com.societix.platformadmin.api.SocietyOnboardingService.OnboardedSociety;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Property-based test for atomic society provisioning (task 32.3; design.md Correctness Property 17;
 * Req 4.1, 13.1, 13.2).
 *
 * <p><strong>Feature: societix-platform, Property 17: Society provisioning atomicity</strong> - for
 * all sequences of randomly generated onboarding attempts (society names that may be blank, too
 * long, or a duplicate of an already-onboarded name; admin emails that may be invalid, reused from
 * an existing account, or fresh; and a random per-attempt failure injection at the admin-association
 * step), applied through {@link OnboardingFixture}, which models the real single-transaction
 * rollback by restoring its in-memory stores whenever an attempt throws, the atomicity invariant
 * holds after <em>every</em> attempt:
 * <ul>
 *   <li>the attempt either fully succeeded - leaving exactly one <em>active</em> society with
 *       exactly one {@code SOCIETY_ADMIN} membership, and the active-society count up by one - or it
 *       failed and <strong>nothing</strong> changed versus the state captured before the attempt (no
 *       new society name, no new active society, no new membership): never a partial or inactive
 *       leftover, never an active society lacking its admin;</li>
 *   <li>globally, the number of active societies always equals the number of successful onboardings
 *       so far;</li>
 *   <li>globally, every active society has exactly one {@code SOCIETY_ADMIN} membership (Req 13.2).</li>
 * </ul>
 *
 * <p><strong>Validates: Requirements 4.1, 13.1, 13.2</strong>
 */
@org.junit.jupiter.api.Tag("property")
@net.jqwik.api.Tag("property")
class SocietyProvisioningAtomicityPropertyTest {

    /** How the society name for an attempt is derived. */
    enum NameKind {
        /** A fresh, valid, unique name. */
        FRESH,
        /** The same name as the attempt {@code reuseIndex} steps back (duplicate-name conflict). */
        DUPLICATE,
        /** Blank/whitespace name (validation failure at tenancy layer). */
        BLANK,
        /** Over-length name (validation failure at tenancy layer). */
        TOO_LONG
    }

    /** How the admin email for an attempt is derived. */
    enum AdminKind {
        /** A fresh, valid, previously-unseen email. */
        FRESH,
        /** Reuse an email already used by a prior successful onboarding (an existing account). */
        REUSED,
        /** A syntactically invalid email (validation failure at identity layer). */
        INVALID
    }

    /**
     * One generated onboarding attempt.
     *
     * @param nameKind     how the society name is chosen
     * @param adminKind    how the admin email is chosen
     * @param injectFail   when true, force the admin-association step to throw for this attempt
     * @param seed         disambiguator for generating fresh names/emails
     * @param reuseIndex   selector into prior names/emails for the DUPLICATE/REUSED kinds
     */
    record Attempt(NameKind nameKind, AdminKind adminKind, boolean injectFail, int seed, int reuseIndex) {
    }

    @Property(tries = 300)
    void provisioningIsAtomic(@ForAll("attempts") List<Attempt> attempts) {
        OnboardingFixture fx = new OnboardingFixture();

        // Names/emails of societies that have been successfully onboarded so far.
        List<String> onboardedNames = new java.util.ArrayList<>();
        List<String> onboardedEmails = new java.util.ArrayList<>();
        long successes = 0;

        for (Attempt attempt : attempts) {
            String name = nameFor(attempt, onboardedNames);
            String email = emailFor(attempt, onboardedEmails);
            String adminName = "Admin " + attempt.seed();

            // Snapshot the full observable state before the attempt.
            Map<UUID, String> namesBefore = new LinkedHashMap<>(fx.societyNames);
            Map<UUID, Boolean> activeBefore = new LinkedHashMap<>(fx.societyActive);
            Set<String> membershipsBefore = new LinkedHashSet<>(fx.societyAdminMemberships);
            long activeBeforeCount = fx.activeSocietyCount();

            RuntimeException failure = attempt.injectFail()
                    ? new ConflictException("injected admin-association failure")
                    : null;

            OnboardedSociety result;
            Throwable thrown;
            if (failure != null) {
                result = null;
                thrown = catchThrowable(() -> fx.onboardWithAdminFailure(name, email, adminName, failure));
            } else {
                Object[] box = new Object[1];
                thrown = catchThrowable(() -> box[0] = fx.onboard(name, email, adminName));
                result = (OnboardedSociety) box[0];
            }

            if (thrown == null) {
                // SUCCESS: exactly one new active society with exactly one SOCIETY_ADMIN.
                assertThat(result).as("successful onboarding returns a result").isNotNull();
                assertThat(fx.isActive(result.societyId()))
                        .as("the onboarded society is active: %s", attempt).isTrue();
                assertThat(fx.societyAdminCount(result.societyId()))
                        .as("the onboarded society has exactly one SOCIETY_ADMIN: %s", attempt).isEqualTo(1);
                assertThat(fx.activeSocietyCount())
                        .as("the active-society count increased by exactly one: %s", attempt)
                        .isEqualTo(activeBeforeCount + 1);
                // The new active society did not exist (as an active society) before.
                assertThat(activeBefore.get(result.societyId())).as("society id is new: %s", attempt).isNull();
                onboardedNames.add(name.trim());
                onboardedEmails.add(email);
                successes++;
            } else {
                // FAILURE: nothing changed at all versus the pre-attempt snapshot.
                assertThat(fx.societyNames)
                        .as("a failed attempt adds no society name: %s", attempt).isEqualTo(namesBefore);
                assertThat(fx.societyActive)
                        .as("a failed attempt changes no active flags: %s", attempt).isEqualTo(activeBefore);
                assertThat(fx.societyAdminMemberships)
                        .as("a failed attempt adds no membership: %s", attempt).isEqualTo(membershipsBefore);
                assertThat(fx.activeSocietyCount())
                        .as("a failed attempt leaves the active count unchanged: %s", attempt)
                        .isEqualTo(activeBeforeCount);
            }

            // GLOBAL invariants after every attempt.
            assertThat(fx.activeSocietyCount())
                    .as("active societies equals successful onboardings after %s", attempt)
                    .isEqualTo(successes);
            for (Map.Entry<UUID, Boolean> e : fx.societyActive.entrySet()) {
                if (Boolean.TRUE.equals(e.getValue())) {
                    assertThat(fx.societyAdminCount(e.getKey()))
                            .as("every active society has exactly one SOCIETY_ADMIN (society %s) after %s",
                                    e.getKey(), attempt)
                            .isEqualTo(1);
                }
            }
            // No inactive/partial leftover: a created-but-inactive society is never committed.
            long inactive = fx.societyActive.values().stream().filter(b -> !b).count();
            assertThat(inactive).as("no inactive/partial leftover society after %s", attempt).isZero();
        }
    }

    private static String nameFor(Attempt attempt, List<String> onboardedNames) {
        return switch (attempt.nameKind()) {
            case FRESH -> "Society-" + attempt.seed() + "-" + UUID.randomUUID();
            case DUPLICATE -> onboardedNames.isEmpty()
                    ? "Society-" + attempt.seed() + "-" + UUID.randomUUID()
                    // Vary the case to also exercise the case-insensitive duplicate guard.
                    : onboardedNames.get(Math.floorMod(attempt.reuseIndex(), onboardedNames.size()))
                            .toUpperCase(Locale.ROOT);
            case BLANK -> "   ";
            case TOO_LONG -> "x".repeat(101);
        };
    }

    private static String emailFor(Attempt attempt, List<String> onboardedEmails) {
        return switch (attempt.adminKind()) {
            case FRESH -> "admin-" + attempt.seed() + "-" + UUID.randomUUID() + "@example.test";
            case REUSED -> onboardedEmails.isEmpty()
                    ? "admin-" + attempt.seed() + "-" + UUID.randomUUID() + "@example.test"
                    : onboardedEmails.get(Math.floorMod(attempt.reuseIndex(), onboardedEmails.size()));
            case INVALID -> "not-an-email-" + attempt.seed();
        };
    }

    @Provide
    Arbitrary<List<Attempt>> attempts() {
        Arbitrary<NameKind> names = Arbitraries.of(NameKind.class);
        Arbitrary<AdminKind> admins = Arbitraries.of(AdminKind.class);
        Arbitrary<Boolean> fail = Arbitraries.of(true, false);
        Arbitrary<Integer> seed = Arbitraries.integers().between(0, 1_000_000);
        Arbitrary<Integer> reuse = Arbitraries.integers().between(0, 20);
        return Combinators.combine(names, admins, fail, seed, reuse)
                .as(Attempt::new)
                .list().ofMinSize(1).ofMaxSize(30);
    }
}
