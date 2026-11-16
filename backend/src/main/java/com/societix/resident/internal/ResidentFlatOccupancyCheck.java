package com.societix.resident.internal;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.societyproperty.api.FlatOccupancyCheck;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Tells the property module whether a flat still has active residents, so it is not deleted while
 * occupied (task 16.1; Req 4.8). Scoped to the current Society like every other read.
 */
@Component
class ResidentFlatOccupancyCheck implements FlatOccupancyCheck {

    private final ResidentAssociationRepository associations;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;

    ResidentFlatOccupancyCheck(ResidentAssociationRepository associations,
                               TenantDataScope tenantDataScope,
                               TenantContext tenantContext) {
        this.associations = associations;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasActiveResidents(UUID flatId) {
        if (flatId == null) {
            return false;
        }
        tenantDataScope.activate();
        return associations.existsBySocietyIdAndFlatIdAndEndAtIsNull(tenantContext.currentSocietyId(), flatId);
    }
}
