package com.societix.platformadmin.api;

import java.util.UUID;

/**
 * Onboards a new Society atomically, associating exactly one initial Society_Admin (task 32.1;
 * design.md "platform-admin" &gt; onboarding; Req 4.1, 13.1, 13.2).
 *
 * <p>This is the platform-administration entry point a Platform_Admin uses to bring a society onto
 * the platform. The operation is authorized against the Permission Matrix
 * ({@code SOCIETY_LIFECYCLE_MANAGE}, platform scope) and runs in a single transaction:
 *
 * <ol>
 *   <li>create the society in an inactive state (it cannot be signed in to yet);</li>
 *   <li>create or find the initial administrator account and attach exactly one SOCIETY_ADMIN
 *       membership for it in the new society (Req 13.2);</li>
 *   <li>only then flip the society to active (Req 13.1).</li>
 * </ol>
 *
 * <p>If the initial-admin association fails for any reason, the whole transaction rolls back: no
 * society record is committed and certainly none is left active (Req 4.1, 13.1). A successful
 * onboarding records audit entries for the society onboarding and the admin association within the
 * same transaction (Req 13.5, 16.1).
 */
public interface SocietyOnboardingService {

    /**
     * The initial administrator to associate with the new society.
     *
     * @param email    the administrator's login email (non-blank)
     * @param fullName the administrator's display name (non-blank)
     */
    record InitialAdmin(String email, String fullName) {
    }

    /**
     * The outcome of a successful onboarding.
     *
     * @param societyId    the newly-created, now-active society id
     * @param societyName  the society display name
     * @param adminUserId  the associated initial administrator's account id
     * @param adminEmail   the administrator's email
     * @param adminNewlyCreated whether a new platform account was created for the administrator
     */
    record OnboardedSociety(
            UUID societyId,
            String societyName,
            UUID adminUserId,
            String adminEmail,
            boolean adminNewlyCreated) {
    }

    /**
     * Onboards a society named {@code name} with {@code initialAdmin} as its sole initial
     * Society_Admin, atomically (Req 4.1, 13.1, 13.2).
     *
     * @param name         the society display name (non-blank, 1–100 characters)
     * @param initialAdmin the single initial administrator (exactly one)
     * @return the onboarded, active society and its administrator
     * @throws com.societix.authorization.api.AuthorizationException if the caller is not a
     *     Platform_Admin with society-lifecycle authority
     * @throws com.societix.common.api.ValidationException if the name or admin details are invalid
     * @throws com.societix.common.api.ConflictException if the admin cannot be associated (e.g. it
     *     already administers the society)
     */
    OnboardedSociety onboardSociety(String name, InitialAdmin initialAdmin);
}
