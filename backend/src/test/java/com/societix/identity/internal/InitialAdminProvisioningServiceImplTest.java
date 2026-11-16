package com.societix.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.societix.common.api.ConflictException;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.InitialAdminProvisioningService.InitialAdmin;
import com.societix.identity.api.InitialAdminProvisioningService.ProvisionedAdmin;
import com.societix.identity.api.MembershipRole;
import com.societix.identity.api.PasswordService;

/**
 * Unit tests for {@link InitialAdminProvisioningServiceImpl} — provisioning exactly one initial
 * Society_Admin for a new society (task 32.1; Req 4.1, 13.2).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("InitialAdminProvisioningServiceImpl")
class InitialAdminProvisioningServiceImplTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private UserSocietyMembershipRepository membershipRepository;
    @Mock
    private PasswordService passwordService;

    private InitialAdminProvisioningServiceImpl service() {
        return new InitialAdminProvisioningServiceImpl(userRepository, membershipRepository, passwordService);
    }

    @Test
    @DisplayName("creates a new account with a hashed (never plaintext) credential and one SOCIETY_ADMIN membership")
    void createsNewAdminAndMembership() {
        UUID society = UUID.randomUUID();
        when(userRepository.findByEmailIgnoreCase("admin@example.test")).thenReturn(Optional.empty());
        when(passwordService.hash(anyString())).thenReturn("$hashed$");
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(i -> i.getArgument(0));
        when(membershipRepository.findByUserIdAndSocietyIdAndRole(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(membershipRepository.saveAndFlush(any(UserSocietyMembership.class)))
                .thenAnswer(i -> i.getArgument(0));

        ProvisionedAdmin result = service().provisionInitialAdmin(
                society, new InitialAdmin("admin@example.test", "Asha Rao"));

        assertThat(result.newlyCreated()).isTrue();
        assertThat(result.email()).isEqualTo("admin@example.test");

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(userCaptor.capture());
        assertThat(userCaptor.getValue().getPasswordHash()).isEqualTo("$hashed$");
        assertThat(userCaptor.getValue().isEmailVerified()).isFalse();

        ArgumentCaptor<UserSocietyMembership> membershipCaptor =
                ArgumentCaptor.forClass(UserSocietyMembership.class);
        verify(membershipRepository).saveAndFlush(membershipCaptor.capture());
        assertThat(membershipCaptor.getValue().getRole()).isEqualTo(MembershipRole.SOCIETY_ADMIN);
        assertThat(membershipCaptor.getValue().getSocietyId()).isEqualTo(society);
    }

    @Test
    @DisplayName("reuses an existing account, creating no new user")
    void reusesExistingAccount() {
        UUID society = UUID.randomUUID();
        User existing = new User("admin@example.test", "Asha Rao");
        when(userRepository.findByEmailIgnoreCase("admin@example.test")).thenReturn(Optional.of(existing));
        when(membershipRepository.findByUserIdAndSocietyIdAndRole(any(), any(), any()))
                .thenReturn(Optional.empty());
        when(membershipRepository.saveAndFlush(any(UserSocietyMembership.class)))
                .thenAnswer(i -> i.getArgument(0));

        ProvisionedAdmin result = service().provisionInitialAdmin(
                society, new InitialAdmin("admin@example.test", "Asha Rao"));

        assertThat(result.newlyCreated()).isFalse();
        assertThat(result.userId()).isEqualTo(existing.getId());
        verify(userRepository, never()).saveAndFlush(any(User.class));
    }

    @Test
    @DisplayName("rejects an admin already holding a SOCIETY_ADMIN membership in the society (Req 4.1)")
    void rejectsDuplicateMembership() {
        UUID society = UUID.randomUUID();
        User existing = new User("admin@example.test", "Asha Rao");
        when(userRepository.findByEmailIgnoreCase("admin@example.test")).thenReturn(Optional.of(existing));
        when(membershipRepository.findByUserIdAndSocietyIdAndRole(
                existing.getId(), society, MembershipRole.SOCIETY_ADMIN))
                .thenReturn(Optional.of(new UserSocietyMembership(
                        existing.getId(), society, MembershipRole.SOCIETY_ADMIN, null)));

        assertThatThrownBy(() -> service().provisionInitialAdmin(
                society, new InitialAdmin("admin@example.test", "Asha Rao")))
                .isInstanceOf(ConflictException.class);

        verify(membershipRepository, never()).saveAndFlush(any(UserSocietyMembership.class));
    }

    @Test
    @DisplayName("rejects a blank email")
    void rejectsBlankEmail() {
        assertThatThrownBy(() -> service().provisionInitialAdmin(
                UUID.randomUUID(), new InitialAdmin("  ", "Asha Rao")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("rejects a blank full name")
    void rejectsBlankName() {
        assertThatThrownBy(() -> service().provisionInitialAdmin(
                UUID.randomUUID(), new InitialAdmin("admin@example.test", "  ")))
                .isInstanceOf(ValidationException.class);
    }
}
