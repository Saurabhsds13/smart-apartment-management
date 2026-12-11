package com.societix.filestorage.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * A brokered, time-limited download link (Req 1.12, 17.7). {@code path} is a relative API path
 * carrying the expiry and signature; it is only issued after the actor was authorized for the file.
 */
public record FileDownloadLink(UUID fileId, String path, OffsetDateTime expiresAt) {
}
