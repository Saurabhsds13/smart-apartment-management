package com.societix.identity.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.common.api.ConflictException;
import com.societix.identity.api.MemberPersonalData;

/**
 * Default {@link MemberPersonalData} (task 36.1; Req 18.5, 18.6, 25.3). Erasure anonymizes the
 * account in place rather than deleting it, so foreign keys from financial and audit records stay
 * valid (Req 18.6).
 */
@Service
class MemberPersonalDataImpl implements MemberPersonalData {

    static final String ERASED_NAME = "Erased user";
    static final String ERASED_EMAIL_DOMAIN = "@erased.invalid";

    private final UserRepository users;
    private final UserSocietyMembershipRepository memberships;

    MemberPersonalDataImpl(UserRepository users, UserSocietyMembershipRepository memberships) {
        this.users = users;
        this.memberships = memberships;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Export> export(UUID societyId, UUID userId) {
        List<UserSocietyMembership> inSociety = inSociety(societyId, userId);
        if (inSociety.isEmpty()) {
            return Optional.empty();
        }
        return users.findById(userId).map(u -> new Export(u.getId(), u.getFullName(), u.getEmail(),
                u.isEmailVerified(), inSociety.stream().map(m -> m.getRole().name()).sorted().toList()));
    }

    @Override
    @Transactional
    public boolean correctFullName(UUID societyId, UUID userId, String fullName) {
        if (inSociety(societyId, userId).isEmpty()) {
            return false;
        }
        return users.findById(userId).map(u -> {
            u.setFullName(fullName);
            users.saveAndFlush(u);
            return true;
        }).orElse(false);
    }

    @Override
    @Transactional
    public Optional<ErasureResult> erase(UUID societyId, UUID userId) {
        List<UserSocietyMembership> inSociety = inSociety(societyId, userId);
        if (inSociety.isEmpty()) {
            return Optional.empty();
        }
        User user = users.findById(userId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        if (user.isPlatformAdmin()) {
            throw new ConflictException("This account cannot be erased through a Society request.");
        }
        int ended = 0;
        for (UserSocietyMembership m : inSociety) {
            if (m.getStatus() != MembershipStatus.ended) {
                m.setStatus(MembershipStatus.ended);
                memberships.save(m);
                ended++;
            }
        }
        memberships.flush();
        boolean activeElsewhere = memberships.findByUserId(userId).stream()
                .anyMatch(m -> m.getStatus() == MembershipStatus.active);
        boolean anonymize = !activeElsewhere;
        if (anonymize) {
            user.setFullName(ERASED_NAME);
            user.setEmail("erased-" + userId + ERASED_EMAIL_DOMAIN);
            user.setEmailVerified(false);
            user.setPasswordHash(null);
            user.setStatus(UserStatus.disabled);
            users.saveAndFlush(user);
        }
        return Optional.of(new ErasureResult(anonymize, ended));
    }

    private List<UserSocietyMembership> inSociety(UUID societyId, UUID userId) {
        if (societyId == null || userId == null) {
            return List.of();
        }
        return memberships.findByUserId(userId).stream()
                .filter(m -> societyId.equals(m.getSocietyId()))
                .toList();
    }
}
