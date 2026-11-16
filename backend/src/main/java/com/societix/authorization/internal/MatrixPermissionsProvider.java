package com.societix.authorization.internal;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.PermissionsProvider;

/** {@link PermissionsProvider} derived from the authoritative {@link PermissionMatrix}. */
@Component
class MatrixPermissionsProvider implements PermissionsProvider {

    @Override
    public Set<String> permissionsFor(Set<MembershipRole> roles, boolean platformAdmin) {
        return Arrays.stream(Permission.values())
                .filter(p -> granted(p, roles, platformAdmin))
                .map(Enum::name)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static boolean granted(Permission p, Set<MembershipRole> roles, boolean platformAdmin) {
        if (platformAdmin
                && PermissionMatrix.scopeFor(MembershipRole.PLATFORM_ADMIN, p) == PermissionScope.PLATFORM) {
            return true;
        }
        return roles.stream().anyMatch(r -> {
            PermissionScope scope = PermissionMatrix.scopeFor(r, p);
            return scope != PermissionScope.NONE && scope != PermissionScope.PLATFORM;
        });
    }
}
