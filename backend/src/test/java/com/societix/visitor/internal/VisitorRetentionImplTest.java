package com.societix.visitor.internal;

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
 * Focused tests for {@link VisitorRetentionImpl} (task 35.1; Req 18.4, 25.5): the SPI delegates to
 * the repository's EXITED-and-expired delete with exactly the society and cutoff it was given, and
 * refuses null arguments so a job can never purge an unscoped/undated set.
 */
@DisplayName("VisitorRetentionImpl")
class VisitorRetentionImplTest {

    private static final UUID SOCIETY = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    private final VisitorRecordRepository repo = mock(VisitorRecordRepository.class);
    private final VisitorRetentionImpl service = new VisitorRetentionImpl(repo);

    @Test
    @DisplayName("purges exited+expired records for exactly the given society and cutoff")
    void delegatesToExitedExpiredDelete() {
        OffsetDateTime cutoff = OffsetDateTime.of(2025, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        when(repo.deleteExitedEnteredBefore(eq(SOCIETY), eq(cutoff))).thenReturn(3);

        int removed = service.purgeExitedVisitorsEnteredBefore(SOCIETY, cutoff);

        assertThat(removed).isEqualTo(3);
    }

    @Test
    @DisplayName("rejects a null society and never touches the repository")
    void rejectsNullSociety() {
        assertThatNullPointerException().isThrownBy(() ->
                service.purgeExitedVisitorsEnteredBefore(null, OffsetDateTime.now(ZoneOffset.UTC)));
        verifyNoInteractions(repo);
    }

    @Test
    @DisplayName("rejects a null cutoff and never touches the repository")
    void rejectsNullCutoff() {
        assertThatNullPointerException().isThrownBy(() ->
                service.purgeExitedVisitorsEnteredBefore(SOCIETY, null));
        verifyNoInteractions(repo);
    }
}
