package com.societix.tenancy.api;

import java.util.UUID;

/**
 * Read-only summary of a Society for other modules (e.g. the sign-in flow checks suspension,
 * Req 13.3; the session response shows the society name).
 *
 * @param id     the Society id
 * @param name   the display name
 * @param active {@code true} unless the Society is suspended
 */
public record SocietySummary(UUID id, String name, boolean active) {
}
