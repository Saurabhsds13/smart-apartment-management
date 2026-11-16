package com.societix.retention.internal;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.societix.notification.api.NotificationRetention;
import com.societix.retention.api.RetentionCategory;
import com.societix.visitor.api.VisitorRetention;

/**
 * Dispatches a retention category to the owning module's tenant-scoped purge SPI (task 35.1). Keeps
 * the retention module from reaching into any other module's tables: visitor and notification each
 * own their purge SPI, and the registry simply routes to it.
 *
 * <p>Called from <em>inside</em> the armed single-society tenant scope
 * ({@code TenantJobScope.callInSociety}), so every delegated purge runs scoped to exactly
 * {@code societyId} (Req 1.10). The {@code societyId} is also passed to each SPI as defence in depth.
 *
 * <h2>Preservation / no-op categories</h2>
 * <ul>
 *   <li><b>AUDIT_SECURITY</b> — audit records are immutable/append-only and financial-adjacent;
 *       this category is <b>preserve</b>, so the purge is a deliberate no-op returning zero.</li>
 *   <li><b>TEMP_UPLOAD</b> — the {@code files} table arrives with task 34.2; until a files purge SPI
 *       is wired here, this category is a documented no-op returning zero.</li>
 * </ul>
 */
@Component
class CategoryPurgeRegistry {

    private final ObjectProvider<VisitorRetention> visitorRetention;
    private final ObjectProvider<NotificationRetention> notificationRetention;

    CategoryPurgeRegistry(ObjectProvider<VisitorRetention> visitorRetention,
                          ObjectProvider<NotificationRetention> notificationRetention) {
        this.visitorRetention = visitorRetention;
        this.notificationRetention = notificationRetention;
    }

    /**
     * Purges the expired data for one category of one society, returning how many rows were removed.
     * Must be called within the society's armed tenant scope.
     */
    int purge(RetentionCategory category, UUID societyId, OffsetDateTime cutoff) {
        switch (category) {
            case VISITOR: {
                VisitorRetention spi = visitorRetention.getIfAvailable();
                return spi == null ? 0 : spi.purgeExitedVisitorsEnteredBefore(societyId, cutoff);
            }
            case NOTIFICATION: {
                NotificationRetention spi = notificationRetention.getIfAvailable();
                return spi == null ? 0 : spi.purgeNotificationsCreatedBefore(societyId, cutoff);
            }
            case AUDIT_SECURITY:
                // Preserve: audit_records are immutable, append-only, and financial-adjacent (V3).
                // The design makes this category subject to audit preservation, so we never delete.
                return 0;
            case TEMP_UPLOAD:
                // The files table (task 34.2) is not present yet; no-op until a files purge SPI exists.
                return 0;
            default:
                throw new IllegalStateException("Unhandled retention category: " + category);
        }
    }
}
