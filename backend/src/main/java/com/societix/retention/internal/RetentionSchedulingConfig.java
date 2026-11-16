package com.societix.retention.internal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables Spring's scheduling so {@link RetentionRunner}'s {@code @Scheduled} sweep fires (task
 * 35.1). Gated on the same {@code societix.retention.scheduled-enabled} flag as the runner
 * ({@code matchIfMissing = true}, so on by default; the {@code test} profile turns it off), so the
 * test suite neither enables scheduling nor starts a scheduler thread.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "societix.retention.scheduled-enabled", havingValue = "true",
        matchIfMissing = true)
class RetentionSchedulingConfig {
}
