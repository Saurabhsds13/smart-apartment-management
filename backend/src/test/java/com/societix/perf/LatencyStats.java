package com.societix.perf;

import java.util.Arrays;
import java.util.List;

/**
 * Percentile helper for the load tests (task 37.2; Req 20.1, 20.2). Uses the nearest-rank method:
 * the p-th percentile of n sorted samples is the value at rank ceil(p/100 * n).
 */
public final class LatencyStats {

    /** Req 20.1 / RD1: ordinary read APIs p95 strictly below this many milliseconds. */
    public static final long READ_P95_TARGET_MS = 300;
    /** Req 20.2 / RD1: ordinary write APIs p95 strictly below this many milliseconds. */
    public static final long WRITE_P95_TARGET_MS = 500;

    private LatencyStats() {
    }

    /** Nearest-rank percentile of the samples (milliseconds); {@code percentile} in (0, 100]. */
    public static long percentile(List<Long> samples, double percentile) {
        if (samples == null || samples.isEmpty()) {
            throw new IllegalArgumentException("samples must not be empty");
        }
        if (!(percentile > 0 && percentile <= 100)) {
            throw new IllegalArgumentException("percentile must be in (0, 100]");
        }
        long[] sorted = samples.stream().mapToLong(Long::longValue).sorted().toArray();
        int rank = (int) Math.ceil(percentile / 100.0 * sorted.length);
        return sorted[Math.max(rank, 1) - 1];
    }

    public static long p95(List<Long> samples) {
        return percentile(samples, 95);
    }

    public static long max(List<Long> samples) {
        return Arrays.stream(samples.stream().mapToLong(Long::longValue).toArray()).max().orElseThrow();
    }
}
