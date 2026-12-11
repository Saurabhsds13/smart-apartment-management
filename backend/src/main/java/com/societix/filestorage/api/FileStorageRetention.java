package com.societix.filestorage.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * SPI through which the retention subsystem (task 35.1; Req 1.10, 18.4) asks the file module to
 * purge expired temporary uploads of one Society. The retention job arms the single-society
 * tenant scope before calling.
 */
public interface FileStorageRetention {

    /**
     * Removes this Society's still-temporary files created strictly before {@code cutoff}, together
     * with their stored bytes. Attached files are preserved.
     *
     * @return the number of files removed
     */
    int purgeTemporaryFilesCreatedBefore(UUID societyId, OffsetDateTime cutoff);
}
