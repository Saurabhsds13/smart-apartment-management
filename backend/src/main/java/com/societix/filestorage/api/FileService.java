package com.societix.filestorage.api;

import java.util.UUID;

/**
 * Secure file upload, storage, and brokered download (task 34.2; Req 1.11, 1.12, 17.6, 17.7).
 *
 * <p>Every operation is authorized server-side and confined to the caller's Society. A file of
 * another Society is not-found. Files start {@code temporary}; the owning domain module calls
 * {@link #markAttached} once it references the file, which exempts it from temp-upload retention.
 */
public interface FileService {

    /**
     * Validates (size, allow-listed type, content matches type) and stores an upload for the
     * caller's Society.
     *
     * @throws com.societix.common.api.ValidationException if the upload is out of policy; nothing is stored
     */
    FileView upload(String originalName, String contentType, byte[] content);

    /** Metadata of a file the caller may access; not-found otherwise. */
    FileView get(UUID fileId);

    /** Issues a download link valid for at most {@link FileUploadPolicy#MAX_LINK_TTL_SECONDS}. */
    FileDownloadLink createDownloadLink(UUID fileId);

    /**
     * Returns the bytes of a file when the link is genuine and unexpired and the caller is still
     * authorized for the file in their own Society.
     *
     * @throws com.societix.authorization.api.AuthorizationException if the link is expired or forged
     */
    FileContent download(UUID fileId, long expiresAtEpochSeconds, String signature);

    /**
     * Metadata of a file that a domain module has already attached ({@link #markAttached}), for any
     * member of the caller's Society. The CALLING MODULE must first have verified that the caller
     * may see the record the file is attached to; a file that is not attached, or is in another
     * Society, is not-found.
     */
    FileView getAttached(UUID fileId);

    /**
     * Like {@link #createDownloadLink} for an attached file, for any member of the caller's
     * Society. Same precondition as {@link #getAttached}: the calling module authorizes first.
     */
    FileDownloadLink createAttachedDownloadLink(UUID fileId);

    /** Marks a file as referenced by a domain record so retention no longer removes it. */
    void markAttached(UUID fileId);
}
