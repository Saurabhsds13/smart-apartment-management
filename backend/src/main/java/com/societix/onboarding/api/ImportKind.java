package com.societix.onboarding.api;

/** What a CSV file contains. */
public enum ImportKind {
    /**
     * Buildings and flats. Columns: {@code building}, {@code flat}, optional {@code wing},
     * {@code floor}, {@code area_sq_ft}. Unknown buildings are created.
     */
    FLATS,
    /**
     * Owner and tenant associations for existing flats and existing active members. Columns:
     * {@code building}, {@code flat}, {@code email}, {@code relation} (OWNER or TENANT).
     */
    RESIDENTS
}