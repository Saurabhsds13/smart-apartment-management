package com.societix.societyproperty.api;

import java.util.UUID;

/**
 * Answers whether a flat still has active resident associations, so a flat with residents cannot
 * be deleted (Req 4.8). Implemented by the resident module, which depends on this module; the
 * inversion keeps societyproperty free of a resident dependency. While no implementation is
 * registered, no resident associations can exist yet.
 */
public interface FlatOccupancyCheck {

    boolean hasActiveResidents(UUID flatId);
}
