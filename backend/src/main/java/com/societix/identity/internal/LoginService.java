package com.societix.identity.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.common.api.ValidationException;
import com.societix.identity.api.AccountLockoutService;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.MfaPolicy;
import com.societix.identity.api.MfaService;
import com.societix.identity.api.PasswordService;
import com.societix.identity.api.SocietixPrincipal;
import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietySummary;

import jakarta.persistence.EntityManager;

/**
 * Verifies a sign-in attempt and builds the session principal (Req 2.1, 2.2, 2.7-2.9, 13.3, 24.1,
 * 24.2, 24.9, A2).
 *
 * <p>Every failure path raises the same {@link BadCredentialsException} so the response never
 * reveals whether the account exists, is locked, is disabled, or belongs to a suspended society
 * (Req 2.2, 2.9). Unknown accounts still pay for a password hash comparison so timing does not
 * reveal existence either. Failed-attempt counters are written in this transaction and must
 * survive the rejection, hence {@code noRollbackFor}.
 */
@Service
public class LoginService {

    /** Outcome of a credential check. */
    public enum Outcome { AUTHENTICATED, MFA_REQUIRED }

    /**
     * @param outcome                 whether the session can be established or a second factor is needed
     * @param principal               the principal to store (null when MFA is still required)
     * @param mfaEnrollmentRequired   a privileged user who must enroll MFA before doing anything else
     */
    public record Result(Outcome outcome, SocietixPrincipal principal, boolean mfaEnrollmentRequired) {
    }

    private final UserRepository userRepository;
    private final UserSocietyMembershipRepository membershipRepository;
    private final PasswordService passwordService;
    private final AccountLockoutService lockoutService;
    private final MfaService mfaService;
    private final SocietyDirectory societyDirectory;
    private final EntityManager entityManager;
    private final boolean mfaEnforcementEnabled;
    private final String timingEqualizerHash;

    public LoginService(
            UserRepository userRepository,
            UserSocietyMembershipRepository membershipRepository,
            PasswordService passwordService,
            AccountLockoutService lockoutService,
            MfaService mfaService,
            SocietyDirectory societyDirectory,
            EntityManager entityManager,
            @Value("${societix.security.mfa-enforcement-enabled:true}") boolean mfaEnforcementEnabled) {
        this.userRepository = userRepository;
        this.membershipRepository = membershipRepository;
        this.passwordService = passwordService;
        this.lockoutService = lockoutService;
        this.mfaService = mfaService;
        this.societyDirectory = societyDirectory;
        this.entityManager = entityManager;
        this.mfaEnforcementEnabled = mfaEnforcementEnabled;
        // A real hash of a random value, compared against for unknown accounts (timing equalization).
        this.timingEqualizerHash = passwordService.hash(UUID.randomUUID() + "-timing-equalizer");
    }

    @Transactional(noRollbackFor = {AuthenticationException.class, ValidationException.class})
    public Result authenticate(String email, String password, String mfaCode, UUID requestedSocietyId) {
        if (email == null || email.isBlank() || password == null || password.isEmpty()) {
            throw invalid();
        }
        if (lockoutService.isLocked(email)) {
            throw invalid();
        }
        User user = userRepository.findByEmailIgnoreCase(email).orElse(null);
        if (user == null) {
            passwordService.verify(password, timingEqualizerHash);
            throw invalid();
        }
        if (!passwordService.verify(password, user.getPasswordHash())) {
            lockoutService.recordFailedAttempt(email);
            throw invalid();
        }
        if (user.getStatus() != UserStatus.active) {
            throw invalid();
        }

        UUID societyId = null;
        Set<MembershipRole> roles = Set.of();
        if (!user.isPlatformAdmin()) {
            societyId = resolveSociety(user.getId(), requestedSocietyId);
            UUID scoped = societyId;
            roles = activeMemberships(user.getId()).stream()
                    .filter(m -> m.getSocietyId().equals(scoped))
                    .map(UserSocietyMembership::getRole)
                    .filter(r -> r != MembershipRole.PLATFORM_ADMIN)
                    .collect(Collectors.toUnmodifiableSet());
        }

        Set<String> roleNames = roles.stream().map(Enum::name).collect(Collectors.toSet());
        boolean mfaMandatory = mfaEnforcementEnabled
                && (user.isPlatformAdmin() || MfaPolicy.isMfaRequiredFor(roleNames));
        boolean enrolled = mfaService.isEnrolled(user.getId());
        boolean enrollmentRequired = false;
        if (enrolled) {
            // Anyone who enrolled (mandatory or optional) is challenged.
            if (mfaCode == null || mfaCode.isBlank()) {
                return new Result(Outcome.MFA_REQUIRED, null, false);
            }
            if (!mfaService.verify(user.getId(), mfaCode)) {
                lockoutService.recordFailedAttempt(email);
                throw invalid();
            }
        } else if (mfaMandatory) {
            // Privileged user without a second factor: the session is restricted to MFA enrollment
            // until it completes (Req 24.9), enforced by MfaEnrollmentGateFilter.
            enrollmentRequired = true;
        }

        lockoutService.recordSuccessfulAttempt(email);
        SocietixPrincipal principal = new SocietixPrincipal(
                user.getId(), user.getEmail(), user.getFullName(), societyId, roles, user.isPlatformAdmin());
        return new Result(Outcome.AUTHENTICATED, principal, enrollmentRequired);
    }

    /** Picks the Society for this session from the user's own verified memberships (A2). */
    private UUID resolveSociety(UUID userId, UUID requestedSocietyId) {
        Set<UUID> societies = activeMemberships(userId).stream()
                .map(UserSocietyMembership::getSocietyId)
                .collect(Collectors.toSet());
        if (societies.isEmpty()) {
            throw invalid();
        }
        UUID chosen;
        if (requestedSocietyId != null) {
            if (!societies.contains(requestedSocietyId)) {
                throw invalid();
            }
            chosen = requestedSocietyId;
        } else if (societies.size() == 1) {
            chosen = societies.iterator().next();
        } else {
            throw new ValidationException("societyId", "selection-required",
                    "Choose which society to sign in to.");
        }
        SocietySummary society = societyDirectory.findById(chosen).orElseThrow(LoginService::invalid);
        if (!society.active()) {
            throw invalid(); // suspended society: sign-in blocked, data retained (Req 13.3, BR9)
        }
        return chosen;
    }

    /**
     * Reads the user's active memberships. Binds app.current_user for this transaction first so
     * the membership_self_read RLS policy (V9) exposes this user's own rows; nothing else.
     */
    private List<UserSocietyMembership> activeMemberships(UUID userId) {
        entityManager.createNativeQuery("select set_config('app.current_user', ?1, true)")
                .setParameter(1, userId.toString())
                .getSingleResult();
        return membershipRepository.findByUserId(userId).stream()
                .filter(m -> m.getStatus() == MembershipStatus.active)
                .toList();
    }

    private static BadCredentialsException invalid() {
        return new BadCredentialsException("Invalid credentials");
    }
}
