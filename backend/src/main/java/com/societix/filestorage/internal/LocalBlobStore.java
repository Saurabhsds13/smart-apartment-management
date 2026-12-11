package com.societix.filestorage.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * {@link BlobStore} on the local file system under a configured root directory that is not served
 * by the web tier. Keys are server-generated; every resolved path is verified to stay inside the
 * root, so a key can never escape it. Files are written under a name without any extension, so a
 * stored upload is never executable by name.
 */
@Component
class LocalBlobStore implements BlobStore {

    private final Path root;

    LocalBlobStore(@Value("${societix.files.storage-dir:}") String storageDir) {
        String dir = storageDir == null || storageDir.isBlank()
                ? System.getProperty("java.io.tmpdir") + java.io.File.separator + "societix-files"
                : storageDir;
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    @Override
    public void write(String storageKey, byte[] content) throws IOException {
        Path target = resolve(storageKey);
        Files.createDirectories(target.getParent());
        Files.write(target, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    @Override
    public byte[] read(String storageKey) throws IOException {
        return Files.readAllBytes(resolve(storageKey));
    }

    @Override
    public void delete(String storageKey) throws IOException {
        Files.deleteIfExists(resolve(storageKey));
    }

    private Path resolve(String storageKey) {
        Path target = root.resolve(storageKey).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return target;
    }
}
