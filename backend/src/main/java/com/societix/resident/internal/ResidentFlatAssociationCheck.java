package com.societix.resident.internal;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.resident.api.FlatAssociationCheck;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/** Default {@link FlatAssociationCheck}, scoped to the current Society (task 20.1; Req 7.2). */
@Component
class ResidentFlatAssociationCheck implements FlatAssociationCheck {

    private final ResidentAssociationRepository associations;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    ResidentFlatAssociationCheck(ResidentAssociationRepository associations,
                                 TenantDataScope tenantDataScope,
                                 TenantContext tenantContext) {
        this.associations = associations;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isActivelyAssociated(UUID flatId, UUID userId) {
        if (flatId == null || userId == null) {
            return false;
        }
        tenantDataScope.activate();
        return associations.existsBySocietyIdAndFlatIdAndUserIdAndEndAtIsNull(
                tenantContext.currentSocietyId(), flatId, userId);
    }
}
