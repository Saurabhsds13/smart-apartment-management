package com.societix.filestorage.internal;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.filestorage.api.FileStorageRetention;

/**
 * File module's {@link FileStorageRetention} (task 35.1 / 34.2; Req 1.10, 18.4): removes expired
 * temporary uploads and their stored bytes. A row whose bytes cannot be deleted is kept so the
 * next run retries it; attached files are never selected.
 */
@Service
class FileStorageRetentionImpl implements FileStorageRetention {

    private final StoredFileRepository files;
    private final BlobStore blobs;

    FileStorageRetentionImpl(StoredFileRepository files, BlobStore blobs) {
        this.files = files;
        this.blobs = blobs;
    }

    @Override
    @Transactional
    public int purgeTemporaryFilesCreatedBefore(UUID societyId, OffsetDateTime cutoff) {
        Objects.requireNonNull(societyId, "societyId must not be null");
        Objects.requireNonNull(cutoff, "cutoff must not be null");
        int removed = 0;
        for (StoredFile f : files.findExpiredTemporary(societyId, cutoff)) {
            try {
                blobs.delete(f.getStorageKey());
            } catch (java.io.IOException e) {
                continue;
            }
            files.delete(f);
            removed++;
        }
        files.flush();
        return removed;
    }
}
