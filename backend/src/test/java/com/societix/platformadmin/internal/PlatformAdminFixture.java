package com.societix.platformadmin.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.internal.AuthorizationServiceImpl;
import com.societix.common.api.NotFoundException;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.PlatformMetrics;
import com.societix.tenancy.api.PlatformMetricsProvider;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietyProvisioning;
import com.societix.tenancy.api.SocietySummary;

/**
 * Builds a {@link PlatformAdministrationServiceImpl} over stateful in-memory stores, the REAL
 * authorization service + Permission Matrix, and a controllable actor (task 32.2).
 *
 * <p>The society store stands in for the tenancy module's {@code societies} table. To model the
 * BR9 "suspension preserves data" guarantee the fixture also keeps a per-society bag of opaque
 * data rows that lifecycle flips must never touch — the tests assert these rows survive a
 * suspend/reactivate round-trip. {@link SocietyProvisioning}, {@link SocietyDirectory}, and
 * {@link PlatformMetricsProvider} are real in-memory implementations so behaviour (not a mock) is
 * exercised; only the {@link AuditService} is a Mockito mock so audit writes can be verified and
 * ordered against the data read.
 */
final class PlatformAdminFixture {

    /** society id -> display name. */
    final Map<UUID, String> societyNames = new LinkedHashMap<>();
    /** society id -> active? (false == suspended). */
    final Map<UUID, Boolean> societyActive = new LinkedHashMap<>();
    /** society id -> an opaque "tenant-owned" data-row count, to prove suspension deletes nothing. */
    final Map<UUID, Integer> societyDataRows = new LinkedHashMap<>();

    final AuditService audit = mock(AuditService.class);
    /** The (spied) directory the service reads through; exposed for {@code InOrder} ordering checks. */
    final SocietyDirectory directory;
    final PlatformAdministrationServiceImpl service;

    private Actor actor;

    PlatformAdminFixture() {
        this.actor = platformAdmin();
        CurrentActor current = () -> actor;

        SocietyProvisioning provisioning = new SocietyProvisioning() {
            @Override
            public UUID createInactive(String name) {
                UUID id = UUID.randomUUID();
                societyNames.put(id, name == null ? "" : name.trim());
                societyActive.put(id, false);
                return id;
            }

            @Override
            public void activate(UUID societyId) {
                requireExists(societyId);
                societyActive.put(societyId, true);
            }

            @Override
            public void suspend(UUID societyId) {
                requireExists(societyId);
                // Status flip only — the data-row bag is deliberately untouched (BR9).
                societyActive.put(societyId, false);
            }

            @Override
            public void reactivate(UUID societyId) {
                requireExists(societyId);
                societyActive.put(societyId, true);
            }

            private void requireExists(UUID societyId) {
                if (!societyNames.containsKey(societyId)) {
                    throw new NotFoundException("Society not found.");
                }
            }
        };

        SocietyDirectory realDirectory = new SocietyDirectory() {
            @Override
            public Optional<SocietySummary> findById(UUID societyId) {
                if (societyId == null || !societyNames.containsKey(societyId)) {
                    return Optional.empty();
                }
                return Optional.of(new SocietySummary(
                        societyId, societyNames.get(societyId), Boolean.TRUE.equals(societyActive.get(societyId))));
            }

            @Override
            public java.util.List<UUID> findActiveSocietyIds() {
                return societyActive.entrySet().stream()
                        .filter(java.util.Map.Entry::getValue)
                        .map(java.util.Map.Entry::getKey)
                        .collect(java.util.stream.Collectors.toList());
            }
        };
        // Spy so the drill-down test can order the data read against the audit write.
        this.directory = org.mockito.Mockito.spy(realDirectory);

        PlatformMetricsProvider metrics = () -> {
            long active = societyActive.values().stream().filter(Boolean::booleanValue).count();
            long suspended = societyActive.values().stream().filter(b -> !b).count();
            return new PlatformMetrics(active + suspended, active, suspended);
        };

        lenient().doNothing().when(audit).record(any(AuditEntry.class));

        this.service = new PlatformAdministrationServiceImpl(
                current, new AuthorizationServiceImpl(), provisioning, this.directory, metrics, audit);
    }

    /** Seeds an active society with {@code dataRows} opaque tenant-owned rows; returns its id. */
    UUID activeSociety(String name, int dataRows) {
        UUID id = UUID.randomUUID();
        societyNames.put(id, name);
        societyActive.put(id, true);
        societyDataRows.put(id, dataRows);
        return id;
    }

    /** Seeds a suspended society with {@code dataRows} opaque tenant-owned rows; returns its id. */
    UUID suspendedSociety(String name, int dataRows) {
        UUID id = activeSociety(name, dataRows);
        societyActive.put(id, false);
        return id;
    }

    boolean isActive(UUID societyId) {
        return Boolean.TRUE.equals(societyActive.get(societyId));
    }

    int dataRows(UUID societyId) {
        return societyDataRows.getOrDefault(societyId, 0);
    }

    PlatformAdminFixture actingAsPlatformAdmin() {
        this.actor = platformAdmin();
        return this;
    }

    PlatformAdminFixture actingAs(MembershipRole role) {
        this.actor = new Actor(UUID.randomUUID(), Set.of(role), Optional.of(UUID.randomUUID()), Set.of(), false);
        return this;
    }

    private static Actor platformAdmin() {
        return new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), true);
    }
}
