package com.societix.platformadmin.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.common.api.ConflictException;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.InitialAdminProvisioningService;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.SocietyProvisioning;

/**
 * Builds a {@link SocietyOnboardingServiceImpl} over stateful in-memory stores, the REAL
 * authorization service + Permission Matrix, and a controllable actor. The society and membership
 * stores stand in for the tenancy and identity modules' persistence.
 *
 * <p><strong>Atomicity modelling.</strong> The real onboarding runs in a single transaction, so a
 * failure after the (inactive) society row is written rolls that row back. This fixture reproduces
 * that boundary in {@link #onboard}: it snapshots both stores before invoking the service and
 * restores them if the call throws. That lets the unit tests assert the Req 13.1 guarantee — a
 * failed onboarding leaves no society (and no membership) — without a database.
 */
final class OnboardingFixture {

    /** society id -> name. */
    final Map<UUID, String> societyNames = new LinkedHashMap<>();
    /** society id -> active?. A society is created inactive and only flipped active on success. */
    final Map<UUID, Boolean> societyActive = new LinkedHashMap<>();
    /** existing (userId -> email) accounts, to simulate finding an existing admin by email. */
    final Map<UUID, String> users = new LinkedHashMap<>();
    /** (societyId, userId, role) tuples representing SOCIETY_ADMIN memberships. */
    final Set<String> societyAdminMemberships = new LinkedHashSet<>();

    final AuditService audit = mock(AuditService.class);
    final SocietyOnboardingServiceImpl service;

    private Actor actor;
    /** When set, the identity provisioning throws this to simulate an admin-association failure. */
    private RuntimeException adminFailure;

    OnboardingFixture() {
        this.actor = platformAdmin();
        CurrentActor current = () -> actor;

        SocietyProvisioning tenancy = new SocietyProvisioning() {
            @Override
            public UUID createInactive(String name) {
                String trimmed = name == null ? "" : name.trim();
                if (trimmed.isEmpty()) {
                    throw new ValidationException("name", "required", "A society name is required.");
                }
                if (trimmed.length() > 100) {
                    throw new ValidationException("name", "length-out-of-range", "Name too long.");
                }
                // Duplicate-name guard mirrors a unique-name rule at the tenancy layer.
                if (societyNames.values().stream().anyMatch(n -> n.equalsIgnoreCase(trimmed))) {
                    throw new ConflictException("A society with that name already exists.");
                }
                UUID id = UUID.randomUUID();
                societyNames.put(id, trimmed);
                societyActive.put(id, false);
                return id;
            }

            @Override
            public void activate(UUID societyId) {
                if (!societyNames.containsKey(societyId)) {
                    throw new NotFoundException("Society not found.");
                }
                societyActive.put(societyId, true);
            }

            @Override
            public void suspend(UUID societyId) {
                if (!societyNames.containsKey(societyId)) {
                    throw new NotFoundException("Society not found.");
                }
                societyActive.put(societyId, false);
            }

            @Override
            public void reactivate(UUID societyId) {
                if (!societyNames.containsKey(societyId)) {
                    throw new NotFoundException("Society not found.");
                }
                societyActive.put(societyId, true);
            }
        };

        InitialAdminProvisioningService identity = (societyId, admin) -> {
            if (adminFailure != null) {
                throw adminFailure;
            }
            String email = admin.email() == null ? "" : admin.email().trim();
            String fullName = admin.fullName() == null ? "" : admin.fullName().trim();
            if (email.isEmpty() || !email.contains("@")) {
                throw new ValidationException("admin.email", "invalid", "Invalid email.");
            }
            if (fullName.isEmpty()) {
                throw new ValidationException("admin.fullName", "required", "Name required.");
            }
            UUID userId = users.entrySet().stream()
                    .filter(e -> e.getValue().equalsIgnoreCase(email))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
            boolean newlyCreated = userId == null;
            if (newlyCreated) {
                userId = UUID.randomUUID();
                users.put(userId, email);
            }
            String key = membershipKey(societyId, userId);
            if (societyAdminMemberships.contains(key)) {
                throw new ConflictException("Already an administrator of this society.");
            }
            societyAdminMemberships.add(key);
            return new InitialAdminProvisioningService.ProvisionedAdmin(userId, email, fullName, newlyCreated);
        };

        // Audit writes join the onboarding transaction; a no-op mock is fine for behaviour here.
        lenient().doNothing().when(audit).record(any(AuditEntry.class));

        this.service = new SocietyOnboardingServiceImpl(
                current, new AuthorizationServiceImpl(), tenancy, identity, audit);
    }

    /**
     * Runs onboarding with the single-transaction boundary modelled: both in-memory stores are
     * snapshotted and restored if the call throws, exactly as a real rollback would (Req 13.1).
     */
    com.societix.platformadmin.api.SocietyOnboardingService.OnboardedSociety onboard(
            String name, String adminEmail, String adminName) {
        Map<UUID, String> namesSnapshot = new LinkedHashMap<>(societyNames);
        Map<UUID, Boolean> activeSnapshot = new LinkedHashMap<>(societyActive);
        Map<UUID, String> usersSnapshot = new LinkedHashMap<>(users);
        Set<String> membershipsSnapshot = new LinkedHashSet<>(societyAdminMemberships);
        try {
            return service.onboardSociety(
                    name,
                    new com.societix.platformadmin.api.SocietyOnboardingService.InitialAdmin(adminEmail, adminName));
        } catch (RuntimeException e) {
            societyNames.clear();
            societyNames.putAll(namesSnapshot);
            societyActive.clear();
            societyActive.putAll(activeSnapshot);
            users.clear();
            users.putAll(usersSnapshot);
            societyAdminMemberships.clear();
            societyAdminMemberships.addAll(membershipsSnapshot);
            throw e;
        }
    }

    OnboardingFixture actingAsPlatformAdmin() {
        this.actor = platformAdmin();
        return this;
    }

    OnboardingFixture actingAs(MembershipRole role) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(UUID.randomUUID()), Set.of(), false);
        return this;
    }

    OnboardingFixture withAdminAssociationFailure(RuntimeException failure) {
        this.adminFailure = failure;
        return this;
    }

    /**
     * Runs a single {@link #onboard} attempt with the admin-association failure forced on for just
     * this attempt (then cleared), so a property test can inject the failure point per step without
     * leaking it into later attempts. Additive helper for task 32.3.
     */
    com.societix.platformadmin.api.SocietyOnboardingService.OnboardedSociety onboardWithAdminFailure(
            String name, String adminEmail, String adminName, RuntimeException failure) {
        RuntimeException previous = this.adminFailure;
        this.adminFailure = failure;
        try {
            return onboard(name, adminEmail, adminName);
        } finally {
            this.adminFailure = previous;
        }
    }

    /** Pre-registers an existing account so onboarding resolves it instead of creating one. */
    UUID existingUser(String email) {
        UUID id = UUID.randomUUID();
        users.put(id, email);
        return id;
    }

    long activeSocietyCount() {
        return societyActive.values().stream().filter(Boolean::booleanValue).count();
    }

    boolean isActive(UUID societyId) {
        return Boolean.TRUE.equals(societyActive.get(societyId));
    }

    long societyAdminCount(UUID societyId) {
        return societyAdminMemberships.stream()
                .filter(k -> k.startsWith(societyId.toString() + "|"))
                .count();
    }

    private static Actor platformAdmin() {
        return new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), true);
    }

    private static String membershipKey(UUID societyId, UUID userId) {
        return societyId + "|" + userId;
    }
}
