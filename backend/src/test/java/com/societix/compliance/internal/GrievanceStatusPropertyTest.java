package com.societix.compliance.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.societix.compliance.api.GrievanceStatus;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

/** Property test for the grievance workflow transitions (task 36.2; Req 25.4). */
class GrievanceStatusPropertyTest {

    /** **Validates: Requirements 25.4**. CLOSED is terminal, no self-moves, and moves only go forward. */
    @Property
    void transitionsOnlyMoveForward(@ForAll GrievanceStatus from, @ForAll GrievanceStatus to) {
        if (from == GrievanceStatus.CLOSED || from == to) {
            assertThat(from.canMoveTo(to)).isFalse();
        }
        if (from.canMoveTo(to)) {
            assertThat(to.ordinal()).isGreaterThan(from.ordinal());
        }
    }
}