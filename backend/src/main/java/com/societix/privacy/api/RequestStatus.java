package com.societix.privacy.api;

/** Handling state of a data-principal request. Persisted by name in lowercase. */
public enum RequestStatus {
    submitted,
    fulfilled,
    rejected
}