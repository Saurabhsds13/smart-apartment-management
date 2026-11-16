package com.societix.identity.internal;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.identity.api.UserContactLookup;

/** Default {@link UserContactLookup} over the platform-level {@code users} table (task 18.1). */
@Service
class UserContactLookupImpl implements UserContactLookup {

    private final UserRepository users;

    UserContactLookupImpl(UserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> verifiedEmail(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return users.findById(userId)
                .filter(u -> u.getStatus() == UserStatus.active && u.isEmailVerified())
                .map(User::getEmail);
    }
}
