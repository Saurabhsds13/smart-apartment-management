package com.societix.compliance.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Children's-data handling flags (task 36.2; Req 25.8). Flagging and listing require
 * {@code PRIVACY_REQUEST_HANDLE}; {@link #handlingFor} is a read other modules call to apply the
 * configured handling and performs no permission check. LEGAL-REVIEW-PENDING (RD10, OQ10).
 */
public interface ChildDataService {

    /** One flag: a user of the current Society and the handling that applies to them. */
    record ChildFlag(UUID subjectUserId, ChildDataHandling handling) {
    }

    /** Flags (or re-flags with new handling) a member of the current Society as a child. */
    ChildFlag flag(UUID subjectUserId, ChildDataHandling handling);

    /** Removes the flag; not-found if the user is not flagged. */
    void unflag(UUID subjectUserId);

    List<ChildFlag> list();

    /** The handling for a user of the current Society, empty if not flagged as a child. */
    Optional<ChildDataHandling> handlingFor(UUID subjectUserId);
}