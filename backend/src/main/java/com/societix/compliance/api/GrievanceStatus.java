package com.societix.compliance.api;

/** Lifecycle of a grievance (Req 25.4). Transitions only move forward, or close early. */
public enum GrievanceStatus {
    OPEN, IN_PROGRESS, RESOLVED, CLOSED;

    /** Whether a grievance in this status may move to {@code next}. */
    public boolean canMoveTo(GrievanceStatus next) {
        if (next == null || next == this) {
            return false;
        }
        return switch (this) {
            case OPEN -> next == IN_PROGRESS || next == RESOLVED || next == CLOSED;
            case IN_PROGRESS -> next == RESOLVED || next == CLOSED;
            case RESOLVED -> next == CLOSED;
            case CLOSED -> false;
        };
    }
}