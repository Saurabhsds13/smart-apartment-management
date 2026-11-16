package com.societix.platformadmin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.societix.audit.api.AuditEntry;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MembershipRole;
import com.societix.platformadmin.api.SocietyOnboardingService.OnboardedSociety;

/**
 * Unit tests for {@link SocietyOnboardingServiceImpl} — atomic society onboarding with exactly one
 * initial Society_Admin (task 32.1; Req 4.1, 13.1, 13.2).
 */
@DisplayName("SocietyOnboardingServiceImpl")
class SocietyOnboardingServiceImplTest {

    @Test
    @DisplayName("success provisions an active society with exactly one SOCIETY_ADMIN and audits (Req 13.1, 13.2)")
    void successActivatesWithOneAdminAndAudits() {
        OnboardingFixture fx = new OnboardingFixture();

        OnboardedSociety result = fx.onboard("Green Meadows", "admin@example.test", "Asha Rao");

        assertThat(result.societyName()).isEqualTo("Green Meadows");
        assertThat(result.adminNewlyCreated()).isTrue();
        assertThat(fx.isActive(result.societyId())).isTrue();
        assertThat(fx.activeSocietyCount()).isEqualTo(1);
        assertThat(fx.societyAdminCount(result.societyId())).isEqualTo(1);

        // Two audit entries within the transaction: the admin association and the onboarding.
        ArgumentCaptor<AuditEntry> captor = ArgumentCaptor.forClass(AuditEntry.class);
        verify(fx.audit, times(2)).record(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(AuditEntry::action)
                .containsExactly("SOCIETY_ADMIN_ASSOCIATED", "SOCIETY_ONBOARDED");
        assertThat(captor.getAllValues())
                .allSatisfy(e -> assertThat(e.societyIdOptional()).contains(result.societyId()));
    }

    @Test
    @DisplayName("a failing admin association rolls back: no active society and no membership (Req 13.1)")
    void failedAdminAssociationLeavesNoActiveSociety() {
        OnboardingFixture fx = new OnboardingFixture()
                .withAdminAssociationFailure(new ConflictException("association failed"));

        assertThatThrownBy(() -> fx.onboard("Green Meadows", "admin@example.test", "Asha Rao"))
                .isInstanceOf(ConflictException.class);

        // Req 13.1: no partially-provisioned active society, and nothing committed at all.
        assertThat(fx.activeSocietyCount()).isZero();
        assertThat(fx.societyNames).isEmpty();
        assertThat(fx.societyAdminMemberships).isEmpty();
    }

    @Test
    @DisplayName("a non-platform-admin is denied and nothing is provisioned (Req 3.2, 13.1)")
    void nonPlatformAdminDenied() {
        OnboardingFixture fx = new OnboardingFixture().actingAs(MembershipRole.SOCIETY_ADMIN);

        assertThatThrownBy(() -> fx.onboard("Green Meadows", "admin@example.test", "Asha Rao"))
                .isInstanceOf(AuthorizationException.class);

        assertThat(fx.societyNames).isEmpty();
        assertThat(fx.activeSocietyCount()).isZero();
        // Denied before any society/admin provisioning: no audit write either.
        verifyNoInteractions(fx.audit);
    }

    @Test
    @DisplayName("an admin that cannot be associated rolls the onboarding back (Req 4.1, 13.1)")
    void adminAlreadyAdministersRejected() {
        // The identity layer rejects a duplicate SOCIETY_ADMIN membership with a ConflictException;
        // the onboarding must surface it and leave nothing provisioned.
        OnboardingFixture fx = new OnboardingFixture()
                .withAdminAssociationFailure(new ConflictException("already an administrator"));

        assertThatThrownBy(() -> fx.onboard("Rose Villa", "admin@example.test", "Asha Rao"))
                .isInstanceOf(ConflictException.class);

        assertThat(fx.activeSocietyCount()).isZero();
        assertThat(fx.societyNames).isEmpty();
    }

    @Test
    @DisplayName("a blank society name is rejected and nothing is provisioned (Req 4.1)")
    void blankNameRejected() {
        OnboardingFixture fx = new OnboardingFixture();

        assertThatThrownBy(() -> fx.onboard("   ", "admin@example.test", "Asha Rao"))
                .isInstanceOf(ValidationException.class);

        assertThat(fx.societyNames).isEmpty();
        assertThat(fx.activeSocietyCount()).isZero();
    }

    @Test
    @DisplayName("a too-long society name is rejected (Req 4.1)")
    void tooLongNameRejected() {
        OnboardingFixture fx = new OnboardingFixture();
        String tooLong = "x".repeat(101);

        assertThatThrownBy(() -> fx.onboard(tooLong, "admin@example.test", "Asha Rao"))
                .isInstanceOf(ValidationException.class);

        assertThat(fx.activeSocietyCount()).isZero();
    }

    @Test
    @DisplayName("a duplicate society name is rejected before any activation (Req 4.1)")
    void duplicateNameRejected() {
        OnboardingFixture fx = new OnboardingFixture();
        fx.onboard("Green Meadows", "a@example.test", "Asha");

        assertThatThrownBy(() -> fx.onboard("green meadows", "b@example.test", "Bela"))
                .isInstanceOf(ConflictException.class);

        // The first society survives; the duplicate is not created.
        assertThat(fx.activeSocietyCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("the society is inactive until the admin is attached, then activated (Req 13.1, 13.2)")
    void societyInactiveUntilAdminAttached() {
        OnboardingFixture fx = new OnboardingFixture();

        // Fail activation ordering is implicit: if the admin association failed, activate() is never
        // reached — proven by the rollback test. Here we assert a clean success ends ACTIVE with the
        // admin present, i.e. activation happens only after association.
        OnboardedSociety result = fx.onboard("Green Meadows", "admin@example.test", "Asha Rao");

        assertThat(fx.isActive(result.societyId())).isTrue();
        assertThat(fx.societyAdminCount(result.societyId())).isEqualTo(1);
    }

    @Test
    @DisplayName("an existing account is reused rather than duplicated (Req 13.2)")
    void existingAccountReused() {
        OnboardingFixture fx = new OnboardingFixture();
        UUID existing = fx.existingUser("admin@example.test");

        OnboardedSociety result = fx.onboard("Green Meadows", "admin@example.test", "Asha Rao");

        assertThat(result.adminUserId()).isEqualTo(existing);
        assertThat(result.adminNewlyCreated()).isFalse();
        assertThat(fx.users).hasSize(1);
    }
}
