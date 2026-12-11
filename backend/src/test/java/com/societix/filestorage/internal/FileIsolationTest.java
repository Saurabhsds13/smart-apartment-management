package com.societix.filestorage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.CurrentActor;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.ValidationException;
import com.societix.filestorage.api.FileContent;
import com.societix.filestorage.api.FileService;
import com.societix.filestorage.api.FileView;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Tenant-isolation guarantees for file access (task 34.4; Req 1.11, 1.12, 17.7). Complements
 * {@link FileServiceImplTest} with the cross-tenant download, link-replay, expiry, rejected-upload
 * and retention-scoping cases. Database-level RLS on {@code files} is covered by
 * {@code FilesRlsIT} (needs Docker).
 */
@DisplayName("File tenant isolation")
class FileIsolationTest {

    private static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path dir;

    private final Map<UUID, StoredFile> rows = new HashMap<>();
    private StoredFileRepository repo;
    private AuditService audit;
    private UUID societyId;
    private Actor actor;
    private FileServiceImpl service;
    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2025-06-15T10:00:00Z");
        societyId = SOCIETY_A;
        actor = member(UUID.randomUUID(), SOCIETY_A, MembershipRole.OWNER);

        repo = mock(StoredFileRepository.class);
        audit = mock(AuditService.class);
        when(repo.saveAndFlush(any(StoredFile.class))).thenAnswer(i -> {
            StoredFile f = i.getArgument(0);
            rows.put(f.getId(), f);
            return f;
        });
        when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i -> {
            StoredFile f = rows.get(i.<UUID>getArgument(1));
            return Optional.ofNullable(f != null && f.getSocietyId().equals(i.<UUID>getArgument(0)) ? f : null);
        });
        TenantContext tenant = mock(TenantContext.class);
        when(tenant.currentSocietyId()).thenAnswer(i -> societyId);
        CurrentActor current = () -> actor;
        Clock clock = new Clock() {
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
        };
        service = new FileServiceImpl(repo, new LocalBlobStore(dir.toString()), new DownloadLinkSigner("k"),
                mock(TenantDataScope.class), tenant, current, audit, new ObjectMapper(), clock);
    }

    private void switchTo(UUID society, MembershipRole role) {
        societyId = society;
        actor = member(UUID.randomUUID(), society, role);
    }

    private static String sig(String path) {
        return path.substring(path.indexOf("sig=") + 4);
    }

    @Test
    @DisplayName("a valid link for society A's file is useless to a Society_Admin of society B")
    void validLinkDeniedAcrossTenants() {
        FileView v = service.upload("a.png", "image/png", PNG);
        var link = service.createDownloadLink(v.id());
        long expires = link.expiresAt().toEpochSecond();
        String sig = sig(link.path());

        switchTo(SOCIETY_B, MembershipRole.SOCIETY_ADMIN);

        assertThatThrownBy(() -> service.download(v.id(), expires, sig)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.get(v.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.createDownloadLink(v.id())).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.markAttached(v.id())).isInstanceOf(NotFoundException.class);
        assertThat(rows.get(v.id()).isAttached()).isFalse();
    }

    @Test
    @DisplayName("a link is bound to its file: it cannot fetch another file of the same society")
    void linkCannotBeReplayedForAnotherFile() {
        FileView first = service.upload("a.png", "image/png", PNG);
        FileView second = service.upload("b.png", "image/png", PNG);
        var link = service.createDownloadLink(first.id());

        assertThatThrownBy(() -> service.download(second.id(), link.expiresAt().toEpochSecond(), sig(link.path())))
                .isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("a link signed for another society's id of the same file id does not verify")
    void signatureBindsSociety() {
        DownloadLinkSigner signer = new DownloadLinkSigner("k");
        UUID file = UUID.randomUUID();
        String s = signer.sign(file, SOCIETY_A, 100L);

        assertThat(signer.verify(file, SOCIETY_A, 100L, s)).isTrue();
        assertThat(signer.verify(file, SOCIETY_B, 100L, s)).isFalse();
        assertThat(signer.verify(file, SOCIETY_A, 101L, s)).isFalse();
        assertThat(signer.verify(file, SOCIETY_A, 100L, null)).isFalse();
        assertThat(new DownloadLinkSigner("other").verify(file, SOCIETY_A, 100L, s)).isFalse();
    }

    @Test
    @DisplayName("an expired link, and a link whose expiry was pushed past 900s, are denied")
    void expiredAndOverlongLinksDenied() {
        FileView v = service.upload("a.png", "image/png", PNG);
        var link = service.createDownloadLink(v.id());
        long expires = link.expiresAt().toEpochSecond();

        now = now.plusSeconds(900);
        assertThatThrownBy(() -> service.download(v.id(), expires, sig(link.path())))
                .isInstanceOf(AuthorizationException.class);

        now = Instant.parse("2025-06-15T10:00:00Z");
        long overlong = now.getEpochSecond() + 901;
        // Even a correctly signed link beyond the maximum TTL is refused.
        String signed = new DownloadLinkSigner("k").sign(v.id(), SOCIETY_A, overlong);
        assertThatThrownBy(() -> service.download(v.id(), overlong, signed)).isInstanceOf(AuthorizationException.class);
    }

    @Test
    @DisplayName("a caller without a society membership is denied before any lookup")
    void noMembershipDenied() {
        actor = new Actor(UUID.randomUUID(), Set.of(), Optional.empty(), Set.of(), false);

        assertThatThrownBy(() -> service.upload("a.png", "image/png", PNG)).isInstanceOf(AuthorizationException.class);
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(AuthorizationException.class);
        verify(repo, never()).findBySocietyIdAndId(any(), any());
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("a rejected upload leaves no row, no blob and no audit record")
    void rejectedUploadIsNotStored() throws Exception {
        assertThatThrownBy(() -> service.upload("a.exe", "application/x-msdownload", PNG))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.upload("a.pdf", "application/pdf", PNG))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> service.upload("a.png", null, PNG)).isInstanceOf(ValidationException.class);

        assertThat(rows).isEmpty();
        verify(repo, never()).saveAndFlush(any());
        verify(audit, never()).record(any());
        try (Stream<Path> files = Files.walk(dir)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    @DisplayName("blob bytes are stored under the owning society's key prefix only")
    void storageKeyIsSocietyPrefixed() {
        FileView a = service.upload("a.png", "image/png", PNG);
        switchTo(SOCIETY_B, MembershipRole.OWNER);
        FileView b = service.upload("a.png", "image/png", PNG);

        assertThat(rows.get(a.id()).getStorageKey()).startsWith(SOCIETY_A + "/");
        assertThat(rows.get(b.id()).getStorageKey()).startsWith(SOCIETY_B + "/");
        assertThat(rows.get(b.id()).getSocietyId()).isEqualTo(SOCIETY_B);
    }

    @Test
    @DisplayName("retention purges only for the society it is asked about")
    void retentionIsSocietyScoped() {
        StoredFileRepository retentionRepo = mock(StoredFileRepository.class);
        when(retentionRepo.findExpiredTemporary(any(), any())).thenReturn(List.of());
        OffsetDateTime cutoff = OffsetDateTime.now(ZoneOffset.UTC);

        int removed = new FileStorageRetentionImpl(retentionRepo, new LocalBlobStore(dir.toString()))
                .purgeTemporaryFilesCreatedBefore(SOCIETY_B, cutoff);

        assertThat(removed).isZero();
        verify(retentionRepo).findExpiredTemporary(SOCIETY_B, cutoff);
        verify(retentionRepo, never()).findExpiredTemporary(SOCIETY_A, cutoff);
    }

    @Test
    @DisplayName("the blob store refuses keys that escape its root")
    void blobStoreRejectsTraversal() {
        LocalBlobStore store = new LocalBlobStore(dir.toString());

        assertThatThrownBy(() -> store.read("../outside")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.write(SOCIETY_A + "/../../x", PNG)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.read("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("the content endpoint serves an attachment with nosniff and no caching")
    void contentEndpointHeaders() throws Exception {
        FileService fs = mock(FileService.class);
        UUID id = UUID.randomUUID();
        FileView view = new FileView(id, "a.png", "image/png", PNG.length, false, UUID.randomUUID(),
                OffsetDateTime.now(ZoneOffset.UTC));
        when(fs.download(id, 5L, "s")).thenReturn(new FileContent(view, PNG));
        when(fs.download(id, 6L, "bad")).thenThrow(new AuthorizationException());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FileController(fs)).build();

        mvc.perform(get("/api/v1/files/{id}/content", id).param("expires", "5").param("sig", "s"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
    }

    private static Actor member(UUID userId, UUID society, MembershipRole role) {
        return new Actor(userId, Set.of(role), Optional.of(society), Set.of(), false);
    }
}
