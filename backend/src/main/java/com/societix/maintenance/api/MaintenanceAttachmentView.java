package com.societix.maintenance.api;

import java.util.UUID;

/**
 * A file attached to a maintenance request (task 42.1). {@code id} identifies the attachment;
 * {@code fileId} is the stored file, downloaded through the brokered link flow.
 */
public record MaintenanceAttachmentView(
        UUID id,
        UUID fileId,
        String name,
        String contentType,
        long sizeBytes,
        UUID addedByUserId) {
}
