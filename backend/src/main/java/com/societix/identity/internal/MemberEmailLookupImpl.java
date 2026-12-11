package com.societix.identity.internal;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.identity.api.MemberEmailLookup;

/** Default {@link MemberEmailLookup} over users and memberships (task 39.2). */
@Service
class MemberEmailLookupImpl implements MemberEmailLookup {

    private final UserSocietyMembershipRepository memberships;

    MemberEmailLookupImpl(UserSocietyMembershipRepository memberships) {
        this.memberships = memberships;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, UUID> activeMembersByEmail(UUID societyId, Collection<String> emails) {
        Map<String, UUID> out = new HashMap<>();
        if (societyId == null || emails == null || emails.isEmpty()) {
            return out;
        }
        Set<String> lowered = emails.stream()
                .filter(e -> e != null && !e.isBlank())
                .map(e -> e.trim().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        if (lowered.isEmpty()) {
            return out;
        }
        List<User> users = memberships.findActiveMembersByLowerEmail(
                societyId, lowered, MembershipStatus.active, UserStatus.active);
        for (User u : users) {
            out.put(u.getEmail().toLowerCase(Locale.ROOT), u.getId());
        }
        return out;
    }
}