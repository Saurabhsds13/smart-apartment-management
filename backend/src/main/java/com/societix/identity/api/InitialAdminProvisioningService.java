package com.societix.identity.api;

import java.util.UUID;

/**
 * Provisions the single initial Society_Admin account for a freshly-created society during
 * onboarding (task 32.1; design.md "platform-admin" &gt; onboarding; Req 4.1, 13.2).
 *
 * <p>Only the identity module may touch the {@code users}/{@code user_society_memberships} tables,
 * so this is the API the {@code platform-admin} onboarding orchestration calls to attach the
 * initial administrator. It runs inside the orchestration's transaction (mandatory propagation): if
 * the association cannot be made (invalid input, or the user already holds a SOCIETY_ADMIN
 * membership in that society), it throws and the whole onboarding rolls back so no partial/active
 * society remains (Req 13.1).
 *
 * <h2>Exactly one initial administrator (Req 13.2)</h2>
 * This creates exactly one {@link MembershipRole#SOCIETY_ADMIN} membership for the provided
 * administrator in the given society. The onboarding entry point accepts a single administrator;
 * supplying more than one is rejected before this is reached.
 *
 * <h2>Credential establishment</h2>
 * The initial admin may be an existing platform account (matched case-insensitively by email) or a
 * brand-new one. A new account is created with a randomly-generated, non-recoverable password hash
 * and an unverified email; no caller-supplied secret is accepted here and no plaintext is ever
 * logged or returned. The administrator sets their own password through the standard
 * password-reset / email-verification flow after onboarding, which the orchestration kicks off.
 */
public interface InitialAdminProvisioningService {

    /**
     * Details of the initial administrator to associate with the new society.
     *
     * @param email    the administrator's login email (non-blank; matched case-insensitively)
     * @param fullName the administrator's display name (non-blank)
     */
    record InitialAdmin(String email, String fullName) {
    }

    /**
     * Summary of the provisioned administrator account returned to the caller.
     *
     * @param userId   the (existing or newly-created) account id
     * @param email    the account email
     * @param fullName the account display name
     * @param newlyCreated whether a new platform account was created for this administrator
     */
    record ProvisionedAdmin(UUID userId, String email, String fullName, boolean newlyCreated) {
    }

    /**
     * Associates exactly one initial Society_Admin with the newly-created {@code societyId}
     * (Req 4.1, 13.2). Creates the account if no platform account matches the email, then creates a
     * single active SOCIETY_ADMIN membership for it in the society.
     *
     * @param societyId the id of the just-created (still inactive) society
     * @param admin     the initial administrator's email and display name
     * @return a summary of the associated administrator account
     * @throws com.societix.common.api.ValidationException if the admin details are missing/invalid
     * @throws com.societix.common.api.ConflictException if the account already holds a SOCIETY_ADMIN
     *     membership in that society (the association cannot be made)
     */
    ProvisionedAdmin provisionInitialAdmin(UUID societyId, InitialAdmin admin);
}
