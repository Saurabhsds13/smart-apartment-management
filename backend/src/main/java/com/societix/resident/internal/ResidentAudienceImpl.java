package com.societix.resident.internal;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.resident.api.ResidentAudience;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link ResidentAudience} (task 19.1; Req 6.3-6.5, 6.7). Tenant-scoped like every other
 * read: isolation is armed and every query names the current Society explicitly.
 */
@Component
class ResidentAudienceImpl implements ResidentAudience {

    private final ResidentAssociationRepository associations;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    ResidentAudienceImpl(ResidentAssociationRepository associations,
                         TenantDataScope tenantDataScope,
                         TenantContext tenantContext) {
        this.associations = associations;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> activeResidentUserIds() {
        tenantDataScope.activate();
        return Set.copyOf(associations.findActiveUserIds(tenantContext.currentSocietyId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> activeResidentUserIds(Collection<UUID> flatIds) {
        if (flatIds == null || flatIds.isEmpty()) {
            return Set.of();
        }
        Set<UUID> ids = new LinkedHashSet<>(flatIds);
        ids.removeIf(Objects::isNull);
        if (ids.isEmpty()) {
            return Set.of();
        }
        tenantDataScope.activate();
        return Set.copyOf(associations.findActiveUserIdsInFlats(tenantContext.currentSocietyId(), ids));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> activeFlatIdsOf(UUID userId) {
        if (userId == null) {
            return Set.of();
        }
        tenantDataScope.activate();
        return Set.copyOf(associations.findActiveFlatIdsOfUser(tenantContext.currentSocietyId(), userId));
    }
}
