package com.societix.identity.internal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.InitialAdminProvisioningService;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.PasswordService;

/**
 * Default {@link InitialAdminProvisioningService} (task 32.1; Req 4.1, 13.2).
 *
 * <p>Runs with {@link Propagation#MANDATORY} so it only executes inside the onboarding
 * orchestration's transaction — the admin association therefore commits atomically with the society
 * creation/activation, and any failure here rolls the whole onboarding back (Req 13.1).
 *
 * <h2>Account resolution and credential</h2>
 * The administrator is matched to an existing platform account by email (case-insensitive) or, if
 * none exists, a new account is created. A new account gets a cryptographically-random,
 * non-recoverable password hash (no caller secret, nothing logged) and an unverified email; the
 * administrator establishes their own password afterwards via the standard password-reset flow,
 * which the orchestration triggers. A single active {@link MembershipRole#SOCIETY_ADMIN} membership
 * is then created for the account in the new society (exactly one, Req 13.2). A pre-existing
 * SOCIETY_ADMIN membership in that society means the association cannot be made and is rejected
 * (Req 4.1).
 */
@Service
public class InitialAdminProvisioningServiceImpl implements InitialAdminProvisioningService {

    /** Max email length, consistent with the login DTO bound. */
    private static final int MAX_EMAIL_LENGTH = 320;
    /** Max display-name length. */
    private static final int MAX_NAME_LENGTH = 200;

    private final UserRepository userRepository;
    private final UserSocietyMembershipRepository membershipRepository;
    private final PasswordService passwordService;

    public InitialAdminProvisioningServiceImpl(
            UserRepository userRepository,
            UserSocietyMembershipRepository membershipRepository,
            PasswordService passwordService) {
        this.userRepository = userRepository;
        this.membershipRepository = membershipRepository;
        this.passwordService = passwordService;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ProvisionedAdmin provisionInitialAdmin(UUID societyId, InitialAdmin admin) {
        if (societyId == null) {
            throw new ValidationException("societyId", "required", "A society is required.");
        }
        if (admin == null) {
            throw new ValidationException("admin", "required", "An initial administrator is required.");
        }
        String email = admin.email() == null ? "" : admin.email().trim();
        String fullName = admin.fullName() == null ? "" : admin.fullName().trim();
        if (email.isEmpty()) {
            throw new ValidationException("admin.email", "required", "An administrator email is required.");
        }
        if (email.length() > MAX_EMAIL_LENGTH || !email.contains("@")) {
            throw new ValidationException("admin.email", "invalid", "The administrator email is invalid.");
        }
        if (fullName.isEmpty()) {
            throw new ValidationException("admin.fullName", "required", "An administrator name is required.");
        }
        if (fullName.length() > MAX_NAME_LENGTH) {
            throw new ValidationException(
                    "admin.fullName", "length-out-of-range",
                    "An administrator name must be at most " + MAX_NAME_LENGTH + " characters.");
        }

        Optional<User> existing = userRepository.findByEmailIgnoreCase(email);
        User user;
        boolean newlyCreated;
        if (existing.isPresent()) {
            user = existing.get();
            newlyCreated = false;
        } else {
            user = new User(email, fullName);
            // Random, non-recoverable credential: the admin sets a real password via reset flow.
            // The plaintext is used only to produce a salted hash and is never stored or logged.
            user.setPasswordHash(passwordService.hash(generateUnguessablePassword()));
            user.setEmailVerified(false);
            user = userRepository.saveAndFlush(user);
            newlyCreated = true;
        }

        // Exactly one initial SOCIETY_ADMIN membership (Req 13.2). An existing one means the
        // association cannot be made — reject so the whole onboarding rolls back (Req 4.1/13.1).
        membershipRepository
                .findByUserIdAndSocietyIdAndRole(user.getId(), societyId, MembershipRole.SOCIETY_ADMIN)
                .ifPresent(m -> {
                    throw new ConflictException("The administrator is already registered for this society.");
                });
        membershipRepository.saveAndFlush(
                new UserSocietyMembership(user.getId(), societyId, MembershipRole.SOCIETY_ADMIN, null));

        return new ProvisionedAdmin(user.getId(), user.getEmail(), user.getFullName(), newlyCreated);
    }

    /**
     * Produces a high-entropy password that satisfies the {@link PasswordService} length policy.
     * It is immediately hashed and discarded — it is never persisted, returned, or logged.
     */
    private static String generateUnguessablePassword() {
        // Two random URL-safe tokens comfortably exceed the 12-char minimum with ample entropy.
        return SingleUseTokens.generateRawToken() + SingleUseTokens.generateRawToken();
    }
}
