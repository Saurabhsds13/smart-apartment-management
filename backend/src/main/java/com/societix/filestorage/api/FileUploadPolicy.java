package com.societix.filestorage.api;

import java.util.Set;

/**
 * The upload policy (Req 17.6): the content-type allow-list and the maximum size. The database
 * constraints of {@code files} (V24) mirror these values.
 */
public final class FileUploadPolicy {

    /** Maximum accepted upload size in bytes (5 MiB). */
    public static final long MAX_SIZE_BYTES = 5L * 1024 * 1024;

    /** Content types that may be uploaded. */
    public static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("image/jpeg", "image/png", "application/pdf");

    /** Longest lifetime of a download link, in seconds (Req 1.12). */
    public static final long MAX_LINK_TTL_SECONDS = 900;

    private FileUploadPolicy() {
    }
}
