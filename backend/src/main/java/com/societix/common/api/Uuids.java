package com.societix.common.api;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * RFC 9562 UUIDv7 generation in Java (design "Conventions": UUID PKs, v7 preferred for index
 * locality). Entities assign their id at construction with {@link #v7()}, so the identifier is
 * known before insert and never depends on ORM generator semantics. The database
 * {@code uuid_generate_v7()} column default remains as a backstop for rows inserted outside JPA.
 */
public final class Uuids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Uuids() {
    }

    /** A new time-ordered version-7 UUID (48-bit Unix-ms timestamp, version 7, RFC variant). */
    public static UUID v7() {
        long millis = System.currentTimeMillis();
        long randA = RANDOM.nextInt(1 << 12);
        long msb = (millis << 16) | (0x7L << 12) | randA;
        long lsb = (RANDOM.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
