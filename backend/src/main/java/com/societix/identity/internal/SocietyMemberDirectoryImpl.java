package com.societix.identity.internal;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.SocietyMemberDirectory;

/** Default {@link SocietyMemberDirectory} over users and memberships (task 16.1). */
@Service
class SocietyMemberDirectoryImpl implements SocietyMemberDirectory {

    private final UserSocietyMembershipRepository memberships;

    SocietyMemberDirectoryImpl(UserSocietyMembershipRepository memberships) {
        this.memberships = memberships;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActiveMember(UUID societyId, UUID userId) {
        if (societyId == null || userId == null) {
            return false;
        }
        return memberships.existsActiveMember(societyId, userId, MembershipStatus.active, UserStatus.active);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveRole(UUID societyId, UUID userId, MembershipRole role) {
        if (societyId == null || userId == null || role == null) {
            return false;
        }
        return memberships.existsActiveMemberWithRole(
                societyId, userId, role, MembershipStatus.active, UserStatus.active);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, MemberSummary> summaries(UUID societyId, Collection<UUID> userIds) {
        Map<UUID, MemberSummary> out = new LinkedHashMap<>();
        if (societyId == null || userIds == null || userIds.isEmpty()) {
            return out;
        }
        for (User u : memberships.findMemberUsers(societyId, Set.copyOf(userIds))) {
            out.put(u.getId(), new MemberSummary(u.getId(), u.getFullName(), u.getEmail()));
        }
        return out;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> searchActiveMembers(UUID societyId, String query, int limit) {
        if (societyId == null || query == null || query.isBlank() || limit <= 0) {
            return Set.of();
        }
        String pattern = "%" + escapeLike(query.trim().toLowerCase(java.util.Locale.ROOT)) + "%";
        return new LinkedHashSet<>(memberships.searchActiveMemberIds(
                societyId, pattern, MembershipStatus.active, PageRequest.of(0, limit)));
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
