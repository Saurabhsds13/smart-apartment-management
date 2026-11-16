package com.societix.tenancy.internal;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.tenancy.api.SocietyProvisioning;

/**
 * Default {@link SocietyProvisioning} over the platform-level {@code societies} table (task 32.1;
 * Req 4.1, 13.1, 13.2).
 *
 * <p>Both operations use {@link Propagation#MANDATORY} so they only ever run inside the onboarding
 * orchestration's transaction. That is what makes provisioning atomic: the inactive society row,
 * the initial-admin association, and the activation all commit together or not at all, so a failure
 * before activation leaves no active (nor any committed) society (Req 13.1).
 *
 * <p>A newly created society is persisted in the {@link SocietyStatus#suspended suspended} state as
 * its pre-activation "inactive" state: it exists but cannot be signed in to (the sign-in flow
 * rejects any non-active society, Req 13.3/BR9), and it is flipped to {@link SocietyStatus#active}
 * only by {@link #activate(UUID)} once the initial administrator is attached.
 */
@Service
class DefaultSocietyProvisioning implements SocietyProvisioning {

    /** Maximum society-name length, consistent with the building-name bound (Req 4.1/4.2). */
    static final int MAX_NAME_LENGTH = 100;

    private final SocietyRepository societyRepository;

    DefaultSocietyProvisioning(SocietyRepository societyRepository) {
        this.societyRepository = societyRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID createInactive(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException("name", "required", "A society name is required.");
        }
        if (trimmed.length() > MAX_NAME_LENGTH) {
            throw new ValidationException(
                    "name", "length-out-of-range",
                    "A society name must be at most " + MAX_NAME_LENGTH + " characters.");
        }
        Society society = new Society(trimmed);
        // Inactive until the initial admin is attached and activate() is called (Req 13.1, 13.2).
        society.setStatus(SocietyStatus.suspended);
        Society saved = societyRepository.saveAndFlush(society);
        return saved.getId();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void activate(UUID societyId) {
        Society society = societyRepository.findById(societyId)
                .orElseThrow(() -> new NotFoundException("Society not found."));
        society.setStatus(SocietyStatus.active);
        societyRepository.saveAndFlush(society);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void suspend(UUID societyId) {
        Society society = societyRepository.findById(societyId)
                .orElseThrow(() -> new NotFoundException("Society not found."));
        // Status flip only — all tenant-owned data is retained (BR9); sign-in is blocked by the
        // login flow rejecting a non-active society (Req 13.3). Idempotent if already suspended.
        society.setStatus(SocietyStatus.suspended);
        societyRepository.saveAndFlush(society);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void reactivate(UUID societyId) {
        Society society = societyRepository.findById(societyId)
                .orElseThrow(() -> new NotFoundException("Society not found."));
        // Restore sign-in by returning to active (Req 13.4). Idempotent if already active.
        society.setStatus(SocietyStatus.active);
        societyRepository.saveAndFlush(society);
    }
}
