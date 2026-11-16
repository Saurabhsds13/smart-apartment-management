package com.societix.communication.api;

/**
 * Who an announcement is aimed at (Req 6.4, 6.5). Stored as the lowercase token of
 * {@code ck_announcements_target_type}.
 */
public enum AnnouncementTargetType {
    /** Every resident of the owning Society; carries no target id (Req 6.4). */
    SOCIETY,
    /** Residents of the flats in one building of the Society (Req 6.5). */
    BUILDING,
    /** Residents of one flat of the Society (Req 6.5). */
    FLAT
}
