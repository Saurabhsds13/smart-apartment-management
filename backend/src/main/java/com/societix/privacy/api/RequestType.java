package com.societix.privacy.api;

/** The kind of data-principal request (Req 25.3). Persisted by name in lowercase. */
public enum RequestType {
    access,
    correction,
    erasure
}