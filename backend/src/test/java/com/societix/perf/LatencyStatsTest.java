package com.societix.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

/** Unit and property tests for the percentile helper used by the opt-in load test (task 37.2). */
class LatencyStatsTest {

    @Test
    void nearestRankP95OfOneToHundredIsNinetyFive() {
        List<Long> samples = new ArrayList<>();
        for (long i = 1; i <= 100; i++) {
            samples.add(i);
        }
        Collections.shuffle(samples);
        assertThat(LatencyStats.p95(samples)).isEqualTo(95);
        assertThat(LatencyStats.percentile(samples, 100)).isEqualTo(100);
    }

    @Test
    void singleSampleIsEveryPercentile() {
        assertThat(LatencyStats.p95(List.of(42L))).isEqualTo(42);
    }

    @Test
    void rejectsEmptyInputAndBadPercentile() {
        assertThatThrownBy(() -> LatencyStats.p95(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LatencyStats.percentile(List.of(1L), 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Property
    void p95IsASampleBoundedByMinAndMax(@ForAll @Size(min = 1, max = 200) List<Long> samples) {
        long p95 = LatencyStats.p95(samples);
        assertThat(samples).contains(p95);
        assertThat(p95).isLessThanOrEqualTo(LatencyStats.max(samples));
        assertThat(p95).isGreaterThanOrEqualTo(Collections.min(samples));
    }
}
