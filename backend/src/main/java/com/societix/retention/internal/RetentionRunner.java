package com.societix.retention.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.societix.retention.api.RetentionService;

/**
 * Scheduled trigger for the retention sweep (task 35.1; design "Background Processing and Scheduled
 * Jobs"). Thin by design: it only invokes {@link RetentionService#runAll()} on a schedule and never
 * contains retention logic itself, so the core is directly callable (by operators and tests) without
 * the schedule.
 *
 * <h2>Guarded so it never runs in tests</h2>
 * The bean is created only when {@code societix.retention.scheduled-enabled} is {@code true}
 * ({@link ConditionalOnProperty} with {@code matchIfMissing = true}, so it is on by default in real
 * profiles). The {@code test} profile sets it to {@code false}, so the general test suite never
 * spins up a scheduler; retention behaviour is verified by driving {@link RetentionService} directly.
 */
@Component
@ConditionalOnProperty(name = "societix.retention.scheduled-enabled", havingValue = "true",
        matchIfMissing = true)
class RetentionRunner {

    private static final Logger log = LoggerFactory.getLogger(RetentionRunner.class);

    private final RetentionService retentionService;

    RetentionRunner(RetentionService retentionService) {
        this.retentionService = retentionService;
    }

    /**
     * Runs the retention sweep daily. The whole sweep is resilient: a failure in one
     * (society, category) is captured on its own job-run record and never aborts the rest
     * (Req 1.10), so this method does not need to catch per-run failures itself. Any unexpected
     * top-level error is logged and swallowed so the scheduler keeps future runs alive.
     */
    @Scheduled(cron = "${societix.retention.cron:0 30 3 * * *}")
    void sweep() {
        try {
            int runs = retentionService.runAll().size();
            log.info("Retention sweep completed: {} (society, category) runs recorded", runs);
        } catch (RuntimeException ex) {
            log.error("Retention sweep failed unexpectedly", ex);
        }
    }
}
