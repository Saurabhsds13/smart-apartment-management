package com.societix.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Focused tests for {@link NotificationRetentionImpl} (task 35.1; Req 18.4, 25.5): the SPI delegates
 * to the repository's created-before delete with exactly the society and cutoff it was given (the
 * delivery rows cascade at the database), and refuses null arguments.
 */
@DisplayName("NotificationRetentionImpl")
class NotificationRetentionImplTest {

    private static final UUID SOCIETY = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    private final NotificationRepository repo = mock(NotificationRepository.class);
    private final NotificationRetentionImpl service = new NotificationRetentionImpl(repo);

    @Test
    @DisplayName("purges notifications created before the cutoff for exactly the given society")
    void delegatesToCreatedBeforeDelete() {
        OffsetDateTime cutoff = OffsetDateTime.of(2024, 6, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        when(repo.deleteCreatedBefore(eq(SOCIETY), eq(cutoff))).thenReturn(5);

        int removed = service.purgeNotificationsCreatedBefore(SOCIETY, cutoff);

        assertThat(removed).isEqualTo(5);
    }

    @Test
    @DisplayName("rejects a null society and never touches the repository")
    void rejectsNullSociety() {
        assertThatNullPointerException().isThrownBy(() ->
                service.purgeNotificationsCreatedBefore(null, OffsetDateTime.now(ZoneOffset.UTC)));
        verifyNoInteractions(repo);
    }

    @Test
    @DisplayName("rejects a null cutoff and never touches the repository")
    void rejectsNullCutoff() {
        assertThatNullPointerException().isThrownBy(() ->
                service.purgeNotificationsCreatedBefore(SOCIETY, null));
        verifyNoInteractions(repo);
    }
}
