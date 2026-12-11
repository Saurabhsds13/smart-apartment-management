package com.societix.filestorage.internal;

import java.io.IOException;

/** Byte storage for uploaded files, kept outside any web-executable path. */
interface BlobStore {

    void write(String storageKey, byte[] content) throws IOException;

    byte[] read(String storageKey) throws IOException;

    /** Deletes the blob; a missing blob is not an error. */
    void delete(String storageKey) throws IOException;
}
