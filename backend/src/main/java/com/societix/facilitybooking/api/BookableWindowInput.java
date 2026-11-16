package com.societix.facilitybooking.api;

/**
 * Raw, unvalidated bookable-window settings as supplied by a caller. Times are {@code "HH:mm"}
 * strings in IST; {@code closeTime} may be {@code "24:00"} (or {@code "00:00"}) for "until
 * midnight". Turned into a validated {@link BookableWindow} by {@link BookableWindow#from}.
 */
public record BookableWindowInput(
        String openTime,
        String closeTime,
        Integer maxAdvanceDays,
        Integer minDurationMinutes,
        Integer maxDurationMinutes,
        Integer slotMinutes) {
}
