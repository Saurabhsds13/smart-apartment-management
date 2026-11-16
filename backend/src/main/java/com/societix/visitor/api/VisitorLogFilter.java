package com.societix.visitor.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Optional filters of the visitor log (task 27.1; Req 10.6). Every field may be null (no filter).
 *
 * @param status      only records in this status
 * @param enteredFrom only records whose entry time is at or after this instant (inclusive)
 * @param enteredTo   only records whose entry time is before this instant (exclusive)
 * @param flatId      only records linked to this flat
 */
public record VisitorLogFilter(
        VisitorStatus status, OffsetDateTime enteredFrom, OffsetDateTime enteredTo, UUID flatId) {

    /** No filtering: the whole log visible to the actor. */
    public static VisitorLogFilter none() {
        return new VisitorLogFilter(null, null, null, null);
    }
}
