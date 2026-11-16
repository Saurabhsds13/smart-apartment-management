package com.societix.tenancy.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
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

import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;

/**
 * Unit tests for {@link DefaultSocietyProvisioning} — creating a society inactive and activating it
 * (task 32.1; Req 4.1, 13.1, 13.2).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DefaultSocietyProvisioning")
class DefaultSocietyProvisioningTest {

    @Mock
    private SocietyRepository societyRepository;

    private DefaultSocietyProvisioning service() {
        return new DefaultSocietyProvisioning(societyRepository);
    }

    @Test
    @DisplayName("createInactive persists a suspended (not-yet-active) society with a trimmed name")
    void createsInactive() {
        when(societyRepository.saveAndFlush(any(Society.class))).thenAnswer(i -> i.getArgument(0));

        UUID id = service().createInactive("  Green Meadows  ");

        ArgumentCaptor<Society> captor = ArgumentCaptor.forClass(Society.class);
        verify(societyRepository).saveAndFlush(captor.capture());
        Society saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("Green Meadows");
        assertThat(saved.getStatus()).isEqualTo(SocietyStatus.suspended);
        assertThat(id).isEqualTo(saved.getId());
    }

    @Test
    @DisplayName("createInactive rejects a blank name (Req 4.1)")
    void rejectsBlankName() {
        assertThatThrownBy(() -> service().createInactive("   "))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("createInactive rejects a name over 100 characters (Req 4.1)")
    void rejectsTooLongName() {
        assertThatThrownBy(() -> service().createInactive("x".repeat(101)))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("activate flips an existing society to active (Req 13.1)")
    void activatesExisting() {
        Society society = new Society("Green Meadows");
        society.setStatus(SocietyStatus.suspended);
        when(societyRepository.findById(society.getId())).thenReturn(Optional.of(society));
        when(societyRepository.saveAndFlush(any(Society.class))).thenAnswer(i -> i.getArgument(0));

        service().activate(society.getId());

        assertThat(society.getStatus()).isEqualTo(SocietyStatus.active);
    }

    @Test
    @DisplayName("activate throws for an unknown society")
    void activateUnknownThrows() {
        UUID missing = UUID.randomUUID();
        when(societyRepository.findById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().activate(missing))
                .isInstanceOf(NotFoundException.class);
    }
}
