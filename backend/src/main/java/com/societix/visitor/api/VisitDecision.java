package com.societix.visitor.api;

/**
 * A resident's decision on a visit to their flat (Req 11.2). Recorded by the approval workflow
 * (task 27.2); once recorded it is final (Req 11.3).
 */
public enum VisitDecision {
    APPROVED,
    DENIED
}
