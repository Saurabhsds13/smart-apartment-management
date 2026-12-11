package com.societix.filestorage.internal;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.authorization.api.PermissionMatrix;
import com.societix.authorization.api.PermissionScope;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.filestorage.api.FileContent;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.filestorage.api.FileService;
import com.societix.filestorage.api.FileUploadPolicy;
import com.societix.filestorage.api.FileView;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link FileService} (task 34.2; Req 1.11, 1.12, 17.6, 17.7).
 *
 * <p>Order of operations: arm tenant isolation, resolve the actor, authorize, then touch data.
 * A file is looked up with the server-derived society id, so another Society's file is not-found.
 * Access to a file is limited to its uploader and to a Society_Admin of the same Society; other
 * modules decide who may see a file they attach by checking their own record before handing out
 * its id.
 *
 * <p>Uploads are validated before anything is stored: non-empty, at most
 * {@link FileUploadPolicy#MAX_SIZE_BYTES}, an allow-listed content type, and leading bytes that
 * match the declared type. The storage key is generated server-side. If the database write fails
 * after the bytes were stored, the bytes are removed again.
 */
@Service
class FileServiceImpl implements FileService {

    static final String FILE_UPLOADED = "FILE_UPLOADED";

    private static final String NOT_FOUND = "The requested resource was not found.";
    private static final String LINK_INVALID = "This download link is invalid or has expired.";
    private static final String DOWNLOAD_PATH = "/api/v1/files/%s/content?expires=%d&sig=%s";
    private static final int MAX_NAME = 255;

    private final StoredFileRepository files;
    private final BlobStore blobs;
    private final DownloadLinkSigner signer;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuditService audit;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    FileServiceImpl(StoredFileRepository files, BlobStore blobs, DownloadLinkSigner signer,
                    TenantDataScope tenantDataScope, TenantContext tenantContext,
                    CurrentActor currentActor, AuditService audit, ObjectMapper objectMapper,
                    Clock clock) {
        this.files = files;
        this.blobs = blobs;
        this.signer = signer;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.audit = audit;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    @Transactional
    public FileView upload(String originalName, String contentType, byte[] content) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireSocietyMember(actor);
        UUID societyId = tenantContext.currentSocietyId();

        String type = normalizeType(contentType);
        validate(type, content);

        UUID id = StoredFile.newId();
        String key = societyId + "/" + id;
        OffsetDateTime now = OffsetDateTime.now(clock);
        StoredFile file = new StoredFile(id, societyId, sanitizeName(originalName), type,
                content.length, key, actor.userId(), now);
        try {
            blobs.write(key, content);
        } catch (IOException e) {
            throw new IllegalStateException("Could not store the uploaded file", e);
        }
        try {
            files.saveAndFlush(file);
            audit.record(AuditEntry.builder()
                    .societyId(societyId)
                    .actorUserId(actor.userId())
                    .action(FILE_UPLOADED)
                    .targetType("File")
                    .targetId(id.toString())
                    .afterSummary(json(summary(file)))
                    .build());
        } catch (RuntimeException e) {
            discard(key);
            throw e;
        }
        return toView(file);
    }

    @Override
    @Transactional(readOnly = true)
    public FileView get(UUID fileId) {
        return toView(requireAccessible(fileId));
    }

    @Override
    @Transactional(readOnly = true)
    public FileView getAttached(UUID fileId) {
        return toView(requireAttached(fileId));
    }

    @Override
    @Transactional(readOnly = true)
    public FileDownloadLink createAttachedDownloadLink(UUID fileId) {
        return linkFor(requireAttached(fileId));
    }

    @Override
    @Transactional(readOnly = true)
    public FileDownloadLink createDownloadLink(UUID fileId) {
        return linkFor(requireAccessible(fileId));
    }

    private FileDownloadLink linkFor(StoredFile file) {
        Instant expires = clock.instant().plusSeconds(FileUploadPolicy.MAX_LINK_TTL_SECONDS);
        long expiresEpoch = expires.getEpochSecond();
        String sig = signer.sign(file.getId(), file.getSocietyId(), expiresEpoch);
        return new FileDownloadLink(file.getId(),
                DOWNLOAD_PATH.formatted(file.getId(), expiresEpoch, sig),
                OffsetDateTime.ofInstant(expires, ZoneOffset.UTC));
    }

    @Override
    @Transactional(readOnly = true)
    public FileContent download(UUID fileId, long expiresAtEpochSeconds, String signature) {
        // Authorization and tenant match first: a missing or other-Society file is not-found.
        // An attached file may be fetched by any member of the Society holding a genuine link: the
        // owning module only hands out such a link after checking access to its own record.
        StoredFile file = requireAccessibleOrAttached(fileId);
        long now = clock.instant().getEpochSecond();
        if (expiresAtEpochSeconds <= now
                || expiresAtEpochSeconds - now > FileUploadPolicy.MAX_LINK_TTL_SECONDS
                || !signer.verify(file.getId(), file.getSocietyId(), expiresAtEpochSeconds, signature)) {
            throw new AuthorizationException();
        }
        try {
            return new FileContent(toView(file), blobs.read(file.getStorageKey()));
        } catch (IOException e) {
            throw new NotFoundException(NOT_FOUND);
        }
    }

    @Override
    @Transactional
    public void markAttached(UUID fileId) {
        StoredFile file = requireAccessible(fileId);
        file.markAttached();
        files.saveAndFlush(file);
    }

    // ------------------------------------------------------------------ helpers

    private StoredFile requireAccessible(UUID fileId) {
        return load(fileId, false);
    }

    private StoredFile requireAccessibleOrAttached(UUID fileId) {
        return load(fileId, true);
    }

    private StoredFile requireAttached(UUID fileId) {
        StoredFile file = load(fileId, true);
        if (!file.isAttached()) {
            throw new NotFoundException(NOT_FOUND);
        }
        return file;
    }

    private StoredFile load(UUID fileId, boolean allowAttached) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        requireSocietyMember(actor);
        UUID societyId = tenantContext.currentSocietyId();
        if (fileId == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        StoredFile file = files.findBySocietyIdAndId(societyId, fileId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND));
        boolean uploader = file.getUploadedByUserId().equals(actor.userId());
        boolean societyAdmin = actor.roles().stream().anyMatch(role ->
                PermissionMatrix.scopeFor(role, Permission.SOCIETY_CONFIG_MANAGE) == PermissionScope.SOCIETY);
        if (!uploader && !societyAdmin && !(allowAttached && file.isAttached())) {
            throw new NotFoundException(NOT_FOUND);
        }
        return file;
    }

    private static void requireSocietyMember(Actor actor) {
        if (actor.societyId().isEmpty() || actor.roles().isEmpty()) {
            throw new AuthorizationException();
        }
    }

    private static String normalizeType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int semi = contentType.indexOf(';');
        String base = semi >= 0 ? contentType.substring(0, semi) : contentType;
        return base.strip().toLowerCase(Locale.ROOT);
    }

    private static void validate(String type, byte[] content) {
        if (content == null || content.length == 0) {
            throw new ValidationException("file", "empty", "Choose a file to upload.");
        }
        if (content.length > FileUploadPolicy.MAX_SIZE_BYTES) {
            throw new ValidationException("file", "too-large",
                    "The file is larger than " + (FileUploadPolicy.MAX_SIZE_BYTES / (1024 * 1024)) + " MB.");
        }
        if (!FileUploadPolicy.ALLOWED_CONTENT_TYPES.contains(type)) {
            throw new ValidationException("file", "type-not-allowed",
                    "Only JPEG, PNG, and PDF files can be uploaded.");
        }
        if (!matchesSignature(type, content)) {
            throw new ValidationException("file", "content-mismatch",
                    "The file content does not match its type.");
        }
    }

    private static boolean matchesSignature(String type, byte[] c) {
        switch (type) {
            case "image/jpeg":
                return startsWith(c, 0xFF, 0xD8, 0xFF);
            case "image/png":
                return startsWith(c, 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A);
            case "application/pdf":
                return startsWith(c, 0x25, 0x50, 0x44, 0x46, 0x2D);
            default:
                return false;
        }
    }

    private static boolean startsWith(byte[] c, int... prefix) {
        if (c.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((c[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    /** Display name only: no path parts, control or markup-significant characters, at most 255 chars. */
    static String sanitizeName(String name) {
        String n = name == null ? "" : name;
        n = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1);
        n = n.replaceAll("[\\p{Cntrl}<>:\"|?*]", "").strip();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) {
            n = "file";
        }
        if (n.length() > MAX_NAME) {
            n = n.substring(0, MAX_NAME);
        }
        return n;
    }

    private void discard(String key) {
        try {
            blobs.delete(key);
        } catch (IOException ignored) {
            // best effort; an orphan blob holds no tenant data reachable through the API
        }
    }

    private static FileView toView(StoredFile f) {
        return new FileView(f.getId(), f.getOriginalName(), f.getContentType(), f.getSizeBytes(),
                f.isAttached(), f.getUploadedByUserId(), f.getCreatedAt());
    }

    private static Map<String, Object> summary(StoredFile f) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("contentType", f.getContentType());
        m.put("sizeBytes", f.getSizeBytes());
        return m;
    }

    private String json(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
