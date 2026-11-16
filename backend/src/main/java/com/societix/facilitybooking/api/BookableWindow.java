package com.societix.facilitybooking.api;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ValidationException;

/**
 * The validated booking rules of a facility (task 29.1; Req 12.1, 12.2, 12.6, RD7). Stored as the
 * {@code facilities.bookable_window} JSON object.
 *
 * <p>All wall-clock rules are evaluated in Indian Standard Time ({@value #ZONE_ID}, UTC+05:30, no
 * daylight saving; Req 23.1):
 * <ul>
 *   <li><b>Daily hours</b> {@code [openTime, closeTime)}: a booking starts and ends on the same IST
 *       day inside these hours. {@code closeTime = 00:00} means "until midnight", so a booking may
 *       end exactly at the next day's 00:00. Overnight windows are not supported.</li>
 *   <li><b>Advance limit</b>: the booking's IST start date is at most {@code maxAdvanceDays} after
 *       today's IST date ({@code 0} = same day only).</li>
 *   <li><b>Granularity</b>: the start lies on {@code openTime + k * slotMinutes} and the duration is
 *       a whole number of slots (so the end is aligned too). {@code slotMinutes} divides a day.</li>
 *   <li><b>Duration bounds</b> {@code [minDurationMinutes, maxDurationMinutes]}, both multiples of
 *       the slot, the maximum fitting inside the daily hours.</li>
 * </ul>
 * Construction validates every rule and throws a {@link ValidationException} carrying one
 * {@link ApiFieldError} per offending field ({@code bookableWindow.<field>}), so an instance is
 * always valid.
 *
 * @param openTime           daily opening time (IST, whole minutes)
 * @param closeTime          daily closing time (IST, whole minutes); {@code 00:00} = midnight
 * @param maxAdvanceDays     0..{@value #MAX_ADVANCE_DAYS} IST days a booking may start ahead of today
 * @param minDurationMinutes shortest booking, a positive multiple of {@code slotMinutes}
 * @param maxDurationMinutes longest booking, a multiple of {@code slotMinutes} within the daily hours
 * @param slotMinutes        booking granularity, {@value #MIN_SLOT_MINUTES}..1440 and a divisor of 1440
 */
public record BookableWindow(
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime openTime,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm") LocalTime closeTime,
        int maxAdvanceDays,
        int minDurationMinutes,
        int maxDurationMinutes,
        int slotMinutes) {

    /** Business time zone for every wall-clock rule (Req 23.1). */
    public static final String ZONE_ID = "Asia/Kolkata";
    public static final ZoneId ZONE = ZoneId.of(ZONE_ID);
    public static final int MAX_ADVANCE_DAYS = 365;
    public static final int MIN_SLOT_MINUTES = 5;
    public static final int MINUTES_PER_DAY = 24 * 60;

    private static final String FIELD = "bookableWindow";
    private static final Pattern HH_MM = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

    /** Why a requested booking window is not permitted, in evaluation order. */
    public enum Violation {
        /** Start or end missing, or start not before end (Req 12.6). */
        INVALID_RANGE,
        /** Start lies before "now" (Req 12.6). */
        IN_PAST,
        /** Start date (IST) is beyond the advance-booking limit. */
        TOO_FAR_AHEAD,
        /** Not inside the daily hours of a single IST day. */
        OUTSIDE_HOURS,
        /** Start or duration not aligned to the slot granularity. */
        MISALIGNED,
        /** Shorter than the minimum duration. */
        TOO_SHORT,
        /** Longer than the maximum duration. */
        TOO_LONG
    }

    public BookableWindow {
        List<ApiFieldError> errors = new ArrayList<>();
        if (openTime == null) {
            errors.add(error("openTime", "required", "An opening time is required."));
        } else if (!wholeMinute(openTime)) {
            errors.add(error("openTime", "format", "Use a time in whole minutes (HH:mm)."));
        }
        if (closeTime == null) {
            errors.add(error("closeTime", "required", "A closing time is required."));
        } else if (!wholeMinute(closeTime)) {
            errors.add(error("closeTime", "format", "Use a time in whole minutes (HH:mm)."));
        }
        int window = -1;
        if (openTime != null && closeTime != null && wholeMinute(openTime) && wholeMinute(closeTime)) {
            window = closeMinute(closeTime) - minuteOfDay(openTime);
            if (window <= 0) {
                errors.add(error("closeTime", "before-open", "The closing time must be after the opening time."));
            }
        }
        if (maxAdvanceDays < 0 || maxAdvanceDays > MAX_ADVANCE_DAYS) {
            errors.add(error("maxAdvanceDays", "range",
                    "Allow between 0 and " + MAX_ADVANCE_DAYS + " days of advance booking."));
        }
        boolean slotValid = slotMinutes >= MIN_SLOT_MINUTES && slotMinutes <= MINUTES_PER_DAY
                && MINUTES_PER_DAY % slotMinutes == 0;
        if (!slotValid) {
            errors.add(error("slotMinutes", "invalid",
                    "The slot length must be at least " + MIN_SLOT_MINUTES + " minutes and divide a day evenly."));
        }
        boolean minValid = minDurationMinutes >= 1 && minDurationMinutes <= MINUTES_PER_DAY;
        boolean maxValid = maxDurationMinutes >= 1 && maxDurationMinutes <= MINUTES_PER_DAY;
        if (!minValid) {
            errors.add(error("minDurationMinutes", "range", "The minimum duration must be between 1 and 1440 minutes."));
        } else if (slotValid && minDurationMinutes % slotMinutes != 0) {
            errors.add(error("minDurationMinutes", "not-multiple-of-slot",
                    "The minimum duration must be a whole number of slots."));
        }
        if (!maxValid) {
            errors.add(error("maxDurationMinutes", "range", "The maximum duration must be between 1 and 1440 minutes."));
        } else if (slotValid && maxDurationMinutes % slotMinutes != 0) {
            errors.add(error("maxDurationMinutes", "not-multiple-of-slot",
                    "The maximum duration must be a whole number of slots."));
        } else if (minValid && maxDurationMinutes < minDurationMinutes) {
            errors.add(error("maxDurationMinutes", "less-than-min",
                    "The maximum duration must not be shorter than the minimum duration."));
        } else if (window > 0 && maxDurationMinutes > window) {
            errors.add(error("maxDurationMinutes", "exceeds-window",
                    "The maximum duration must fit within the daily hours."));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The bookable window is invalid.", errors);
        }
    }

    /**
     * Parses and validates raw caller input. Every missing or malformed field is reported at once.
     *
     * @throws ValidationException if the input is absent or any rule is violated
     */
    public static BookableWindow from(BookableWindowInput in) {
        if (in == null) {
            throw new ValidationException(FIELD, "required", "Bookable window settings are required.");
        }
        List<ApiFieldError> errors = new ArrayList<>();
        LocalTime open = parseTime("openTime", in.openTime(), false, errors);
        LocalTime close = parseTime("closeTime", in.closeTime(), true, errors);
        requireInt("maxAdvanceDays", in.maxAdvanceDays(), errors);
        requireInt("minDurationMinutes", in.minDurationMinutes(), errors);
        requireInt("maxDurationMinutes", in.maxDurationMinutes(), errors);
        requireInt("slotMinutes", in.slotMinutes(), errors);
        if (!errors.isEmpty()) {
            throw new ValidationException("The bookable window is invalid.", errors);
        }
        return new BookableWindow(open, close, in.maxAdvanceDays(), in.minDurationMinutes(),
                in.maxDurationMinutes(), in.slotMinutes());
    }

    /** Length of the daily hours in minutes. */
    public int windowMinutes() {
        return closeMinute(closeTime) - minuteOfDay(openTime);
    }

    /** Whether the window is open until midnight ({@code closeTime = 00:00}). */
    public boolean closesAtMidnight() {
        return LocalTime.MIDNIGHT.equals(closeTime);
    }

    /**
     * Whether a booking of {@code [start, end)} is permitted at {@code now} by these rules
     * (shorthand for {@link #check} returning empty). Conflicts and capacity are not checked here.
     */
    public boolean permits(Instant start, Instant end, Instant now) {
        return check(start, end, now).isEmpty();
    }

    /**
     * Evaluates {@code [start, end)} against these rules at {@code now}, returning the first
     * violation in {@link Violation} order, or empty if the booking window is permitted.
     *
     * @throws IllegalArgumentException if {@code now} is null
     */
    public Optional<Violation> check(Instant start, Instant end, Instant now) {
        if (now == null) {
            throw new IllegalArgumentException("now is required");
        }
        if (start == null || end == null || !start.isBefore(end)) {
            return Optional.of(Violation.INVALID_RANGE);
        }
        if (start.isBefore(now)) {
            return Optional.of(Violation.IN_PAST);
        }
        LocalDateTime localStart = LocalDateTime.ofInstant(start, ZONE);
        LocalDateTime localEnd = LocalDateTime.ofInstant(end, ZONE);
        LocalDate day = localStart.toLocalDate();
        LocalDate today = LocalDate.ofInstant(now, ZONE);
        if (day.isAfter(today.plusDays(maxAdvanceDays))) {
            return Optional.of(Violation.TOO_FAR_AHEAD);
        }
        LocalDateTime opens = day.atTime(openTime);
        LocalDateTime closes = closesAtMidnight() ? day.plusDays(1).atStartOfDay() : day.atTime(closeTime);
        if (localStart.isBefore(opens) || localEnd.isAfter(closes)) {
            return Optional.of(Violation.OUTSIDE_HOURS);
        }
        long slotSeconds = slotMinutes * 60L;
        Duration offset = Duration.between(opens, localStart);
        Duration length = Duration.between(start, end);
        if (offset.getNano() != 0 || offset.getSeconds() % slotSeconds != 0
                || length.getNano() != 0 || length.getSeconds() % slotSeconds != 0) {
            return Optional.of(Violation.MISALIGNED);
        }
        long minutes = length.toMinutes();
        if (minutes < minDurationMinutes) {
            return Optional.of(Violation.TOO_SHORT);
        }
        if (minutes > maxDurationMinutes) {
            return Optional.of(Violation.TOO_LONG);
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ helpers

    private static LocalTime parseTime(String field, String raw, boolean allowMidnightEnd, List<ApiFieldError> errors) {
        String v = raw == null ? "" : raw.strip();
        if (v.isEmpty()) {
            errors.add(error(field, "required", "A time is required."));
            return null;
        }
        if (allowMidnightEnd && "24:00".equals(v)) {
            return LocalTime.MIDNIGHT;
        }
        if (!HH_MM.matcher(v).matches()) {
            errors.add(error(field, "format", "Use a 24-hour time such as 06:00 (HH:mm)."));
            return null;
        }
        return LocalTime.of(Integer.parseInt(v.substring(0, 2)), Integer.parseInt(v.substring(3, 5)));
    }

    private static void requireInt(String field, Integer value, List<ApiFieldError> errors) {
        if (value == null) {
            errors.add(error(field, "required", "A value is required."));
        }
    }

    private static boolean wholeMinute(LocalTime t) {
        return t.getSecond() == 0 && t.getNano() == 0;
    }

    private static int minuteOfDay(LocalTime t) {
        return t.getHour() * 60 + t.getMinute();
    }

    /** Closing minute of day, where {@code 00:00} (midnight) counts as the end of the day. */
    private static int closeMinute(LocalTime close) {
        return LocalTime.MIDNIGHT.equals(close) ? MINUTES_PER_DAY : minuteOfDay(close);
    }

    private static ApiFieldError error(String field, String code, String message) {
        return new ApiFieldError(FIELD + "." + field, code, message);
    }
}
