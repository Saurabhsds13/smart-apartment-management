package com.societix.platformadmin.internal;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.identity.api.InitialAdminProvisioningService;
import com.societix.identity.api.InitialAdminProvisioningService.ProvisionedAdmin;
import com.societix.platformadmin.api.SocietyOnboardingService;
import com.societix.tenancy.api.SocietyProvisioning;

/**
 * Default {@link SocietyOnboardingService} orchestrating atomic society provisioning (task 32.1;
 * Req 4.1, 13.1, 13.2).
 *
 * <p>Everything runs in one {@link Transactional transaction}. The order matters for Req 13.1/13.2:
 * the society is created <em>inactive</em>, the sole initial Society_Admin is attached, and only
 * then is the society activated. If the admin association throws (invalid input, or the account
 * already administers the society), the transaction rolls back and no active — indeed no committed —
 * society remains. The audit writes join this same transaction (the {@link AuditService} uses
 * mandatory propagation), so onboarding and its audit trail commit atomically (Req 13.5, 16.1).
 */
@Service
class SocietyOnboardingServiceImpl implements SocietyOnboardingService {

    private final CurrentActor currentActor;
    private final AuthorizationService authorizationService;
    private final SocietyProvisioning societyProvisioning;
    private final InitialAdminProvisioningService adminProvisioning;
    private final AuditService auditService;

    SocietyOnboardingServiceImpl(
            CurrentActor currentActor,
            AuthorizationService authorizationService,
            SocietyProvisioning societyProvisioning,
            InitialAdminProvisioningService adminProvisioning,
            AuditService auditService) {
        this.currentActor = currentActor;
        this.authorizationService = authorizationService;
        this.societyProvisioning = societyProvisioning;
        this.adminProvisioning = adminProvisioning;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public OnboardedSociety onboardSociety(String name, SocietyOnboardingService.InitialAdmin initialAdmin) {
        Actor actor = currentActor.require();
        // Platform-scope authority to onboard a society (Req 3.2, 13.1). A non-platform-admin is denied.
        authorizationService.checkPermission(actor, Permission.SOCIETY_LIFECYCLE_MANAGE);

        if (initialAdmin == null) {
            throw new com.societix.common.api.ValidationException(
                    "admin", "required", "Exactly one initial administrator is required.");
        }

        // 1) Society created inactive — not operational, cannot be signed in to (Req 13.1).
        UUID societyId = societyProvisioning.createInactive(name);

        // 2) Attach exactly one initial Society_Admin. A failure here rolls the whole thing back,
        //    so no active (or committed) society survives (Req 4.1, 13.1, 13.2).
        ProvisionedAdmin admin = adminProvisioning.provisionInitialAdmin(
                societyId,
                new InitialAdminProvisioningService.InitialAdmin(initialAdmin.email(), initialAdmin.fullName()));

        // 3) Only now is the society activated — an active society always has its initial admin (Req 13.2).
        societyProvisioning.activate(societyId);

        // Audit the admin association and the onboarding, atomically within this transaction.
        auditService.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("SOCIETY_ADMIN_ASSOCIATED")
                .targetType("UserSocietyMembership")
                .targetId(admin.userId().toString())
                .afterSummary("{\"role\":\"SOCIETY_ADMIN\",\"newAccount\":" + admin.newlyCreated() + "}")
                .build());
        auditService.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action("SOCIETY_ONBOARDED")
                .targetType("Society")
                .targetId(societyId.toString())
                .afterSummary("{\"status\":\"active\",\"adminUserId\":\"" + admin.userId() + "\"}")
                .build());

        return new OnboardedSociety(
                societyId,
                name == null ? null : name.trim(),
                admin.userId(),
                admin.email(),
                admin.newlyCreated());
    }
}
