package com.societix.communication.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Announcements of the CURRENT Society (task 19.1; Req 6.1-6.7). The Society is always the
 * server-derived Tenant_Context; no method accepts a society id (Req 1.2, BR1).
 */
public interface AnnouncementService {

    /** Maximum title length (Req 6.2). */
    int MAX_TITLE = 200;
    /** Maximum body length (Req 6.2). */
    int MAX_BODY = 5000;

    /**
     * Publishes an announcement and creates exactly one in-app notification for each distinct
     * targeted resident, in the same transaction (Req 6.1, 6.3). Requires
     * {@code ANNOUNCEMENT_PUBLISH}.
     *
     * <p>A {@code null} target type means the whole Society (Req 6.4). An empty or oversized title,
     * an oversized body, or a building/flat target that does not exist in the current Society is a
     * validation error and nothing is created (Req 6.2, 6.6).
     */
    AnnouncementView publish(String title, String body, AnnouncementTargetType targetType, UUID targetId);

    /**
     * Announcements visible to the signed-in user, newest first (Req 6.7). Society-scoped viewers
     * (publishers and staff) see all of the Society's announcements; residents see society-wide
     * announcements and those aimed at a building or flat they are actively associated with.
     */
    PageResponse<AnnouncementView> list(int page, int size);

    /** One announcement visible to the signed-in user; anything else is not-found (Req 1.7). */
    AnnouncementView get(UUID announcementId);
}
