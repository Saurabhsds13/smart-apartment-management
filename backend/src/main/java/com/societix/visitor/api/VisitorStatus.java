package com.societix.visitor.api;

/**
 * Presence state of a visitor record (task 27.1; Req 10.1, 10.4).
 *
 * <pre>
 *   INSIDE --exit--> EXITED
 * </pre>
 * A record is created INSIDE by recording an entry; EXITED is final. There is no other way to
 * create a record, so an exit can never exist without its entry (Edge-VisitorExitWithoutEntry).
 */
public enum VisitorStatus {
    INSIDE,
    EXITED
}
