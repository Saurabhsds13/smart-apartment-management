package com.societix.filestorage.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Metadata of a stored file. The storage key is internal and never exposed. */
public record FileView(
        UUID id,
        String originalName,
        String contentType,
        long sizeBytes,
        boolean attached,
        UUID uploadedByUserId,
        OffsetDateTime createdAt) {
}
