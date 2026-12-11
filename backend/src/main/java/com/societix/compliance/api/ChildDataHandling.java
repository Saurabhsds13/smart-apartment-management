package com.societix.compliance.api;

/** The configured handling applied to a Data_Principal flagged as a child (Req 25.8). */
public enum ChildDataHandling {
    GUARDIAN_CONSENT_REQUIRED,
    RESTRICT_PROCESSING
}