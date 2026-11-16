package com.societix.maintenance.api;

/**
 * Lifecycle states of a maintenance request (task 20.1; Req 7.1, 7.3, 7.5, 7.6).
 *
 * <pre>
 *   OPEN --assign--> ASSIGNED --> IN_PROGRESS --> RESOLVED
 *                       ^  (re-assign from ASSIGNED / IN_PROGRESS)
 * </pre>
 * RESOLVED is final.
 */
public enum MaintenanceStatus {
    OPEN,
    ASSIGNED,
    IN_PROGRESS,
    RESOLVED;

    /**
     * Whether assigned staff (or a manager) may move a request from this status to {@code next}
     * through a status update (Req 7.5). Assignment itself is a separate operation.
     */
    public boolean canTransitionTo(MaintenanceStatus next) {
        return (this == ASSIGNED && next == IN_PROGRESS) || (this == IN_PROGRESS && next == RESOLVED);
    }

    /** Whether the request may be (re-)assigned in this status (Req 7.3). */
    public boolean isAssignable() {
        return this != RESOLVED;
    }
}
