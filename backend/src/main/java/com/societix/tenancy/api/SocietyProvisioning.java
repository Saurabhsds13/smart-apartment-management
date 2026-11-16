package com.societix.tenancy.api;

import java.util.UUID;

import org.springframework.transaction.annotation.Propagation;

/**
 * Platform-level provisioning of the tenant root — creating a Society and flipping it to its
 * operational (active) state (task 32.1; design.md "platform-admin" &gt; onboarding; Req 4.1, 13.1,
 * 13.2).
 *
 * <p>{@code societies} is the platform-level tenant root (not tenant-owned), so this contract is
 * <strong>not</strong> tenant-scoped. It exposes only the two provisioning primitives the
 * onboarding orchestration needs; it deliberately does not expose generic CRUD. Authorization for
 * the overall onboarding is enforced by the caller (the {@code platform-admin} module), which runs
 * the whole sequence in a single transaction so a provisioning failure leaves <em>no</em> active
 * society (Req 13.1).
 *
 * <h2>Two-step provisioning (Req 13.1, 13.2)</h2>
 * A society is first {@link #createInactive(String) created inactive} so it cannot be signed in to
 * (the {@code suspended} status blocks sign-in exactly like a suspended society, BR9/Req 13.3), the
 * initial administrator is associated, and only then is the society {@link #activate(UUID)
 * activated}. If anything between the two steps fails, the enclosing transaction rolls back and the
 * inactive society row is never committed — there is no partially-provisioned active society.
 *
 * <h2>Lifecycle transitions (Req 13.3, 13.4, BR9)</h2>
 * {@link #suspend(UUID)} and {@link #reactivate(UUID)} flip an active society to
 * {@code suspended} and back. Both are pure status flips: suspension <strong>retains all of the
 * society's data</strong> — no row is deleted (BR9) — and only blocks sign-in, which the sign-in
 * flow already enforces by rejecting any non-active society (Req 13.3). Reactivation restores
 * sign-in by returning the society to {@code active} (Req 13.4). Like the provisioning primitives
 * these run with {@link Propagation#MANDATORY} so the caller's platform-admin transaction owns the
 * change together with its audit record (Req 13.5).
 */
public interface SocietyProvisioning {

    /**
     * Creates a new Society in an <em>inactive</em> (not-yet-active) state with the given name and
     * returns its id. The society is not operational and cannot be signed in to until
     * {@link #activate(UUID)} flips it to active. The name is validated (non-blank, 1–100 chars,
     * Req 4.1) and trimmed.
     *
     * @param name the society display name (non-blank, 1–100 characters after trimming)
     * @return the new society's id
     * @throws com.societix.common.api.ValidationException if the name is null, blank, or longer
     *     than 100 characters
     */
    UUID createInactive(String name);

    /**
     * Flips a previously {@link #createInactive(String) created} society to the active, operational
     * state (Req 13.1). Called only after the initial Society_Admin association has succeeded, so an
     * active society always has its initial administrator (Req 13.2).
     *
     * @param societyId the id returned by {@link #createInactive(String)}
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    void activate(UUID societyId);

    /**
     * Flips an {@link #activate(UUID) active} society to the {@code suspended} state (Req 13.3,
     * BR9). This is a status change only: every one of the society's tenant-owned records is
     * retained — nothing is deleted — and the sole effect is that the society's users can no longer
     * sign in (the sign-in flow rejects any non-active society). Idempotent: suspending an
     * already-suspended society is a no-op that leaves it suspended.
     *
     * @param societyId the society to suspend
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    void suspend(UUID societyId);

    /**
     * Flips a {@link #suspend(UUID) suspended} society back to the {@code active} state (Req 13.4),
     * restoring sign-in for the society's users. Idempotent: reactivating an already-active society
     * is a no-op that leaves it active.
     *
     * @param societyId the society to reactivate
     * @throws com.societix.common.api.NotFoundException if no such society exists
     */
    void reactivate(UUID societyId);
}
