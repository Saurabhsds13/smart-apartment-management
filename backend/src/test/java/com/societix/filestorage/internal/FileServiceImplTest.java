package com.societix.filestorage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.CurrentActor;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.filestorage.api.FileUploadPolicy;
import com.societix.filestorage.api.FileView;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Behaviour of {@link FileServiceImpl} (task 34.2; Req 1.11, 1.12, 17.6, 17.7) against a real
 * {@link LocalBlobStore} on a temp directory and an in-memory metadata store.
 */
@DisplayName("File service")
class FileServiceImplTest {

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path dir;

    private final Map<UUID, StoredFile> rows = new HashMap<>();
    private MutableClock clock;
    private UUID societyId;
    private Actor actor;
    private FileServiceImpl service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2025-06-15T10:00:00Z"));
        societyId = SOCIETY_A;
        actor = resident(UUID.randomUUID(), SOCIETY_A);

        StoredFileRepository repo = mock(StoredFileRepository.class);
        when(repo.saveAndFlush(any(StoredFile.class))).thenAnswer(i -> {
            StoredFile f = i.getArgument(0);
            rows.put(f.getId(), f);
            return f;
        });
        // Tenant filter + explicit society predicate: only the caller's society's rows are visible.
        when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i -> {
            StoredFile f = rows.get(i.<UUID>getArgument(1));
            return Optional.ofNullable(f != null && f.getSocietyId().equals(i.<UUID>getArgument(0)) ? f : null);
        });

        TenantContext tenant = mock(TenantContext.class);
        when(tenant.currentSocietyId()).thenAnswer(i -> societyId);
        CurrentActor current = () -> actor;

        service = new FileServiceImpl(repo, new LocalBlobStore(dir.toString()),
                new DownloadLinkSigner("test-key"), mock(TenantDataScope.class), tenant, current,
                mock(AuditService.class), new ObjectMapper(), clock);
    }

    @Test
    @DisplayName("a valid upload is stored under a server-generated key and listed as temporary")
    void validUploadIsStored() throws Exception {
        FileView v = service.upload("..\\..\\evil<name>.png", "image/png; charset=x", PNG);

        assertThat(v.originalName()).isEqualTo("evilname.png");
        assertThat(v.contentType()).isEqualTo("image/png");
        assertThat(v.attached()).isFalse();
        StoredFile row = rows.get(v.id());
        assertThat(row.getStorageKey()).isEqualTo(SOCIETY_A + "/" + v.id());
        assertThat(Files.readAllBytes(dir.resolve(row.getStorageKey()))).isEqualTo(PNG);
    }

    @Test
    @DisplayName("out-of-policy uploads are rejected and nothing is stored")
    void outOfPolicyUploadsAreRejected() throws Exception {
        byte[] tooBig = new byte[(int) FileUploadPolicy.MAX_SIZE_BYTES + 1];
        System.arraycopy(PNG, 0, tooBig, 0, PNG.length);

        assertThatThrownBy(() -> service.upload("a.png", "image/png", tooBig)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.upload("a.html", "text/html", "<script>".getBytes()))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.upload("a.png", "image/png", "not a png".getBytes()))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.upload("a.png", "image/png", new byte[0]))
                .isInstanceOf(ValidationException.class);

        assertThat(rows).isEmpty();
        try (Stream<Path> files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    @DisplayName("a download link expires within 900 seconds and works until then")
    void linkTtlAndExpiry() {
        FileView v = service.upload("a.png", "image/png", PNG);
        FileDownloadLink link = service.createDownloadLink(v.id());

        long expires = link.expiresAt().toEpochSecond();
        assertThat(expires - clock.instant().getEpochSecond()).isLessThanOrEqualTo(900);
        String sig = link.path().substring(link.path().indexOf("sig=") + 4);

        assertThat(service.download(v.id(), expires, sig).bytes()).isEqualTo(PNG);

        clock.advanceSeconds(901);
        assertThatThrownBy(() -> service.download(v.id(), expires, sig)).isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("a forged signature or an extended expiry is denied")
    void forgedLinkIsDenied() {
        FileView v = service.upload("a.png", "image/png", PNG);
        long expires = service.createDownloadLink(v.id()).expiresAt().toEpochSecond();
        String sig = service.createDownloadLink(v.id()).path().replaceAll(".*sig=", "");

        assertThatThrownBy(() -> service.download(v.id(), expires, "forged")).isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> service.download(v.id(), expires + 3600, sig)).isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("another society's file, and another member's file, is not found")
    void crossTenantAndOtherMemberAreNotFound() {
        FileView v = service.upload("a.png", "image/png", PNG);

        societyId = SOCIETY_B;
        actor = resident(actor.userId(), SOCIETY_B);
        assertThatThrownBy(() -> service.get(v.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.createDownloadLink(v.id())).isInstanceOf(NotFoundException.class);

        societyId = SOCIETY_A;
        actor = resident(UUID.randomUUID(), SOCIETY_A);
        assertThatThrownBy(() -> service.get(v.id())).isInstanceOf(NotFoundException.class);

        actor = new Actor(UUID.randomUUID(), Set.of(MembershipRole.SOCIETY_ADMIN),
                Optional.of(SOCIETY_A), Set.of(), false);
        assertThat(service.get(v.id()).id()).isEqualTo(v.id());
    }

    @Test
    @DisplayName("markAttached flips the file to attached")
    void markAttached() {
        FileView v = service.upload("a.png", "image/png", PNG);
        service.markAttached(v.id());
        assertThat(service.get(v.id()).attached()).isTrue();
    }

    @Test
    @DisplayName("retention removes only expired temporary files and their bytes")
    void retentionPurgesExpiredTemporaryOnly() throws Exception {
        FileView old = service.upload("old.png", "image/png", PNG);
        FileView keep = service.upload("keep.png", "image/png", PNG);
        service.markAttached(keep.id());

        StoredFileRepository repo = mock(StoredFileRepository.class);
        when(repo.findExpiredTemporary(any(), any())).thenReturn(java.util.List.of(rows.get(old.id())));
        int removed = new FileStorageRetentionImpl(repo, new LocalBlobStore(dir.toString()))
                .purgeTemporaryFilesCreatedBefore(SOCIETY_A, OffsetDateTime.now(ZoneOffset.UTC));

        assertThat(removed).isEqualTo(1);
        assertThat(Files.exists(dir.resolve(rows.get(old.id()).getStorageKey()))).isFalse();
        assertThat(Files.exists(dir.resolve(rows.get(keep.id()).getStorageKey()))).isTrue();
    }

    private static Actor resident(UUID userId, UUID society) {
        return new Actor(userId, Set.of(MembershipRole.OWNER), Optional.of(society), Set.of(), false);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advanceSeconds(long s) {
            now = now.plusSeconds(s);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
