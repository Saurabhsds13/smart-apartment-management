package com.societix.filestorage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.common.api.NotFoundException;
import com.societix.filestorage.api.FileDownloadLink;
import com.societix.filestorage.api.FileUploadPolicy;
import com.societix.filestorage.api.FileView;
import com.societix.identity.api.MembershipRole;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;

/**
 * Property 16: File URL expiry and authorization (TTL ≤ 900 s, tenant-authorized).
 *
 * <p>Unit-level: the real {@link FileServiceImpl} and {@link DownloadLinkSigner} over an in-memory
 * blob store and metadata store; no Docker.
 *
 * <p><strong>Validates: Requirements 1.11, 1.12</strong>
 */
class FileUrlExpiryAuthorizationPropertyTest {

    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    /** Roles that are society members but hold no society-wide file access (non-admin). */
    private static final MembershipRole[] NON_ADMIN = {
        MembershipRole.OWNER, MembershipRole.TENANT_RESIDENT, MembershipRole.FAMILY_MEMBER,
        MembershipRole.SECURITY_GUARD, MembershipRole.ACCOUNTANT, MembershipRole.FACILITY_MANAGER,
        MembershipRole.MAINTENANCE_STAFF
    };

    /** A link's expiry is in the future and at most 900 s ahead; it works until then, never after. */
    @Property(tries = 100)
    void linkExpiresWithinTtlAndStopsWorkingAtExpiry(
            @ForAll @LongRange(min = 1_000_000_000L, max = 2_000_000_000L) long startEpoch,
            @ForAll @LongRange(min = 0, max = 2_000) long elapsed) {
        Fixture f = new Fixture(startEpoch);
        FileView v = f.service.upload("a.png", "image/png", PNG);
        FileDownloadLink link = f.service.createDownloadLink(v.id());

        long expires = link.expiresAt().toEpochSecond();
        assertThat(expires).isGreaterThan(startEpoch);
        assertThat(expires - startEpoch).isLessThanOrEqualTo(FileUploadPolicy.MAX_LINK_TTL_SECONDS);
        assertThat(link.path()).contains("expires=" + expires);
        String sig = sigOf(link);

        f.clock.advanceSeconds(elapsed);
        if (startEpoch + elapsed < expires) {
            assertThat(f.service.download(v.id(), expires, sig).bytes()).isEqualTo(PNG);
        } else {
            assertThatThrownBy(() -> f.service.download(v.id(), expires, sig))
                    .isInstanceOf(AuthorizationException.class);
        }
    }

    /** A link cannot be extended past 900 s or forged: any other expiry or signature is denied. */
    @Property(tries = 100)
    void extendedOrForgedLinksAreDenied(
            @ForAll @LongRange(min = 1, max = 100_000) long extra,
            @ForAll("garbageSignatures") String garbage) {
        Fixture f = new Fixture(1_750_000_000L);
        FileView v = f.service.upload("a.png", "image/png", PNG);
        FileDownloadLink link = f.service.createDownloadLink(v.id());
        long expires = link.expiresAt().toEpochSecond();
        String sig = sigOf(link);

        assertThatThrownBy(() -> f.service.download(v.id(), expires + extra, sig))
                .isInstanceOf(AuthorizationException.class);
        if (!garbage.equals(sig)) {
            assertThatThrownBy(() -> f.service.download(v.id(), expires, garbage))
                    .isInstanceOf(AuthorizationException.class);
        }
        assertThatThrownBy(() -> f.service.download(v.id(), expires, null))
                .isInstanceOf(AuthorizationException.class);
    }

    /**
     * Only the uploader or a Society_Admin of the owning Society obtains a link or content; any
     * other member, and any actor of another Society (even a Society_Admin), gets not-found.
     */
    @Property(tries = 150)
    void onlyTenantAuthorizedActorsGetLinksAndContent(
            @ForAll("roles") MembershipRole role,
            @ForAll boolean sameSociety,
            @ForAll boolean sameUser) {
        Fixture f = new Fixture(1_750_000_000L);
        FileView v = f.service.upload("a.png", "image/png", PNG);
        FileDownloadLink link = f.service.createDownloadLink(v.id());
        long expires = link.expiresAt().toEpochSecond();
        String sig = sigOf(link);

        UUID society = sameSociety ? Fixture.SOCIETY_A : Fixture.SOCIETY_B;
        UUID user = sameUser ? f.uploaderId : UUID.randomUUID();
        f.societyId = society;
        f.actor = new Actor(user, Set.of(role), Optional.of(society), Set.of(), false);

        boolean authorized = sameSociety && (sameUser || role == MembershipRole.SOCIETY_ADMIN);
        if (authorized) {
            assertThat(f.service.createDownloadLink(v.id()).fileId()).isEqualTo(v.id());
            assertThat(f.service.download(v.id(), expires, sig).bytes()).isEqualTo(PNG);
        } else {
            assertThatThrownBy(() -> f.service.createDownloadLink(v.id())).isInstanceOf(NotFoundException.class);
            // A valid, unexpired link does not help an unauthorized or other-tenant actor.
            assertThatThrownBy(() -> f.service.download(v.id(), expires, sig)).isInstanceOf(NotFoundException.class);
        }
    }

    @Provide
    Arbitrary<MembershipRole> roles() {
        return Arbitraries.of(NON_ADMIN).flatMap(r -> Arbitraries.of(r, MembershipRole.SOCIETY_ADMIN));
    }

    @Provide
    Arbitrary<String> garbageSignatures() {
        return Arbitraries.strings().ofMaxLength(60);
    }

    private static String sigOf(FileDownloadLink link) {
        return link.path().substring(link.path().indexOf("sig=") + 4);
    }

    // ------------------------------------------------------------------ fixture

    private static final class Fixture {
        static final UUID SOCIETY_A = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        static final UUID SOCIETY_B = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

        final Map<UUID, StoredFile> rows = new HashMap<>();
        final Map<String, byte[]> blobs = new HashMap<>();
        final MutableClock clock;
        final UUID uploaderId = UUID.randomUUID();
        UUID societyId = SOCIETY_A;
        Actor actor = new Actor(uploaderId, Set.of(MembershipRole.OWNER), Optional.of(SOCIETY_A), Set.of(), false);
        final FileServiceImpl service;

        Fixture(long startEpoch) {
            clock = new MutableClock(Instant.ofEpochSecond(startEpoch));
            StoredFileRepository repo = mock(StoredFileRepository.class);
            when(repo.saveAndFlush(any(StoredFile.class))).thenAnswer(i -> {
                StoredFile file = i.getArgument(0);
                rows.put(file.getId(), file);
                return file;
            });
            when(repo.findBySocietyIdAndId(any(), any())).thenAnswer(i -> {
                StoredFile file = rows.get(i.<UUID>getArgument(1));
                return Optional.ofNullable(
                        file != null && file.getSocietyId().equals(i.<UUID>getArgument(0)) ? file : null);
            });
            TenantContext tenant = mock(TenantContext.class);
            when(tenant.currentSocietyId()).thenAnswer(i -> societyId);
            BlobStore store = new BlobStore() {
                @Override
                public void write(String key, byte[] content) {
                    blobs.put(key, content);
                }

                @Override
                public byte[] read(String key) throws IOException {
                    byte[] b = blobs.get(key);
                    if (b == null) {
                        throw new IOException("missing");
                    }
                    return b;
                }

                @Override
                public void delete(String key) {
                    blobs.remove(key);
                }
            };
            service = new FileServiceImpl(repo, store, new DownloadLinkSigner("test-key"),
                    mock(TenantDataScope.class), tenant, () -> actor, mock(AuditService.class),
                    new ObjectMapper(), clock);
        }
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
