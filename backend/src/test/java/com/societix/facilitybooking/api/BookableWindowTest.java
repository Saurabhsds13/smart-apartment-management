package com.societix.facilitybooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.BookableWindow.Violation;

@DisplayName("BookableWindow (task 29.1; Req 12.1, 12.2, 12.6)")
class BookableWindowTest {

    /** 06:00-22:00 IST, 30 days ahead, 30-240 minutes in 30-minute slots. */
    private static final BookableWindow DAYTIME = BookableWindow.from(
            new BookableWindowInput("06:00", "22:00", 30, 30, 240, 30));
    /** 2025-06-15 11:30 IST. */
    private static final Instant NOW = Instant.parse("2025-06-15T06:00:00Z");

    /** An IST wall-clock time as an instant. */
    private static Instant ist(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(BookableWindow.ZONE).toInstant();
    }

    private static Optional<Violation> check(BookableWindow w, String start, String end, Instant now) {
        return w.check(ist(start), ist(end), now);
    }

    private static List<String> fields(Throwable e) {
        return ((ValidationException) e).getFieldErrors().stream().map(ApiFieldError::field).toList();
    }

    @Nested
    @DisplayName("validation")
    class Validation {

        @Test
        @DisplayName("a valid input parses into typed values")
        void parses() {
            assertThat(DAYTIME.openTime()).isEqualTo(LocalTime.of(6, 0));
            assertThat(DAYTIME.closeTime()).isEqualTo(LocalTime.of(22, 0));
            assertThat(DAYTIME.windowMinutes()).isEqualTo(16 * 60);
            assertThat(DAYTIME.closesAtMidnight()).isFalse();
        }

        @ParameterizedTest(name = "closeTime {0}")
        @ValueSource(strings = {"24:00", "00:00"})
        @DisplayName("closing at midnight is accepted as 24:00 or 00:00")
        void midnightClose(String close) {
            BookableWindow w = BookableWindow.from(new BookableWindowInput("00:00", close, 0, 60, 1440, 60));
            assertThat(w.closesAtMidnight()).isTrue();
            assertThat(w.windowMinutes()).isEqualTo(1440);
        }

        @ParameterizedTest(name = "\"{0}\"")
        @ValueSource(strings = {"6:00", "24:00", "25:00", "06:60", "06:00:00", "noon", " "})
        @DisplayName("malformed opening times are rejected")
        void badOpen(String open) {
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput(open, "22:00", 30, 30, 240, 30)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.openTime"));
        }

        @ParameterizedTest(name = "close {0}")
        @ValueSource(strings = {"06:00", "05:30"})
        @DisplayName("closing at or before opening is rejected (no overnight windows)")
        void closeNotAfterOpen(String close) {
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", close, 30, 30, 240, 30)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.closeTime"));
        }

        @Test
        @DisplayName("missing input and missing fields are all reported")
        void missing() {
            assertThatThrownBy(() -> BookableWindow.from(null))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow"));
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput(null, null, null, null, null, null)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).hasSize(6));
        }

        @ParameterizedTest(name = "maxAdvanceDays {0}")
        @ValueSource(ints = {-1, 366})
        @DisplayName("the advance limit is 0..365 days")
        void advanceRange(int days) {
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "22:00", days, 30, 240, 30)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.maxAdvanceDays"));
            assertThat(BookableWindow.from(new BookableWindowInput("06:00", "22:00", 0, 30, 240, 30))).isNotNull();
            assertThat(BookableWindow.from(new BookableWindowInput("06:00", "22:00", 365, 30, 240, 30))).isNotNull();
        }

        @ParameterizedTest(name = "slotMinutes {0}")
        @ValueSource(ints = {0, 4, 7, 50, 1441})
        @DisplayName("the slot must be at least 5 minutes and divide a day evenly")
        void badSlot(int slot) {
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "22:00", 30, 60, 240, slot)))
                    .isInstanceOf(ValidationException.class)
                    .satisfies(e -> assertThat(fields(e)).contains("bookableWindow.slotMinutes"));
        }

        @Test
        @DisplayName("durations must be slot multiples, ordered, and fit inside the daily hours")
        void durations() {
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "22:00", 30, 45, 240, 30)))
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.minDurationMinutes"));
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "22:00", 30, 120, 60, 30)))
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.maxDurationMinutes"));
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "08:00", 30, 30, 150, 30)))
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.maxDurationMinutes"));
            assertThatThrownBy(() -> BookableWindow.from(new BookableWindowInput("06:00", "22:00", 30, 0, 240, 30)))
                    .satisfies(e -> assertThat(fields(e)).containsExactly("bookableWindow.minDurationMinutes"));
        }

        @Test
        @DisplayName("serializes times as HH:mm for the API")
        void json() throws Exception {
            String json = JsonMapper.builder().findAndAddModules().build().writeValueAsString(DAYTIME);
            assertThat(json).contains("\"openTime\":\"06:00\"", "\"closeTime\":\"22:00\"", "\"slotMinutes\":30");
        }
    }

    @Nested
    @DisplayName("permits / check")
    class Permits {

        @Test
        @DisplayName("an aligned booking inside the hours, ahead of now, within limits is permitted")
        void permitted() {
            assertThat(DAYTIME.permits(ist("2025-06-16T10:00"), ist("2025-06-16T12:00"), NOW)).isTrue();
            assertThat(check(DAYTIME, "2025-06-16T06:00", "2025-06-16T10:00", NOW)).isEmpty(); // opening, max
            assertThat(check(DAYTIME, "2025-06-16T21:30", "2025-06-16T22:00", NOW)).isEmpty(); // closing, min
        }

        @Test
        @DisplayName("start must be before end")
        void range() {
            assertThat(check(DAYTIME, "2025-06-16T10:00", "2025-06-16T10:00", NOW)).contains(Violation.INVALID_RANGE);
            assertThat(check(DAYTIME, "2025-06-16T12:00", "2025-06-16T10:00", NOW)).contains(Violation.INVALID_RANGE);
            assertThat(DAYTIME.check(null, ist("2025-06-16T10:00"), NOW)).contains(Violation.INVALID_RANGE);
            assertThatThrownBy(() -> DAYTIME.check(ist("2025-06-16T10:00"), ist("2025-06-16T11:00"), null))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("a start in the past is rejected; starting exactly now is allowed")
        void past() {
            assertThat(check(DAYTIME, "2025-06-15T11:00", "2025-06-15T12:00", NOW)).contains(Violation.IN_PAST);
            assertThat(DAYTIME.check(NOW.minusSeconds(1), ist("2025-06-15T12:30"), NOW)).contains(Violation.IN_PAST);
            assertThat(check(DAYTIME, "2025-06-15T11:30", "2025-06-15T12:30", NOW)).isEmpty();
        }

        @Test
        @DisplayName("the advance limit counts IST calendar days from today (IST)")
        void advance() {
            assertThat(check(DAYTIME, "2025-07-15T21:00", "2025-07-15T22:00", NOW)).isEmpty();
            assertThat(check(DAYTIME, "2025-07-16T06:00", "2025-07-16T07:00", NOW)).contains(Violation.TOO_FAR_AHEAD);
        }

        @Test
        @DisplayName("'today' is the IST date even when the UTC date differs (IST midnight boundary)")
        void istToday() {
            BookableWindow sameDay = BookableWindow.from(new BookableWindowInput("06:00", "22:00", 0, 30, 240, 30));
            // 2025-06-14T18:30Z is 2025-06-15 00:00 IST: already "today" in IST although UTC says 14th.
            Instant istMidnight = Instant.parse("2025-06-14T18:30:00Z");
            assertThat(check(sameDay, "2025-06-15T06:00", "2025-06-15T07:00", istMidnight)).isEmpty();
            // One second earlier is still 2025-06-14 in IST, so the 15th is a day ahead.
            assertThat(check(sameDay, "2025-06-15T06:00", "2025-06-15T07:00", istMidnight.minusSeconds(1)))
                    .contains(Violation.TOO_FAR_AHEAD);
        }

        @Test
        @DisplayName("bookings must lie inside the IST daily hours")
        void hours() {
            assertThat(check(DAYTIME, "2025-06-16T05:30", "2025-06-16T06:30", NOW)).contains(Violation.OUTSIDE_HOURS);
            assertThat(check(DAYTIME, "2025-06-16T21:30", "2025-06-16T22:30", NOW)).contains(Violation.OUTSIDE_HOURS);
            // 06:00-08:00 UTC is 11:30-13:30 IST (inside); 00:00-02:00 UTC is 05:30-07:30 IST (outside).
            assertThat(DAYTIME.check(Instant.parse("2025-06-16T06:00:00Z"), Instant.parse("2025-06-16T08:00:00Z"), NOW))
                    .isEmpty();
            assertThat(DAYTIME.check(Instant.parse("2025-06-16T00:00:00Z"), Instant.parse("2025-06-16T02:00:00Z"), NOW))
                    .contains(Violation.OUTSIDE_HOURS);
        }

        @Test
        @DisplayName("a midnight-closing window allows ending at 00:00 but not crossing midnight")
        void midnight() {
            BookableWindow evening = BookableWindow.from(new BookableWindowInput("18:00", "24:00", 30, 60, 240, 60));
            assertThat(check(evening, "2025-06-16T22:00", "2025-06-17T00:00", NOW)).isEmpty();
            assertThat(check(evening, "2025-06-16T23:00", "2025-06-17T01:00", NOW)).contains(Violation.OUTSIDE_HOURS);

            BookableWindow allDay = BookableWindow.from(new BookableWindowInput("00:00", "00:00", 30, 60, 1440, 60));
            assertThat(check(allDay, "2025-06-16T00:00", "2025-06-17T00:00", NOW)).isEmpty();
            assertThat(check(allDay, "2025-06-16T23:00", "2025-06-17T01:00", NOW)).contains(Violation.OUTSIDE_HOURS);
            // DAYTIME closes at 22:00, so it never reaches midnight.
            assertThat(check(DAYTIME, "2025-06-16T21:00", "2025-06-17T00:00", NOW)).contains(Violation.OUTSIDE_HOURS);
        }

        @Test
        @DisplayName("start and duration must align to the slot, measured from opening time")
        void alignment() {
            assertThat(check(DAYTIME, "2025-06-16T10:15", "2025-06-16T11:15", NOW)).contains(Violation.MISALIGNED);
            assertThat(check(DAYTIME, "2025-06-16T10:00", "2025-06-16T10:45", NOW)).contains(Violation.MISALIGNED);
            assertThat(DAYTIME.check(ist("2025-06-16T10:00").plusSeconds(1), ist("2025-06-16T11:00"), NOW))
                    .contains(Violation.MISALIGNED);
            BookableWindow offset = BookableWindow.from(new BookableWindowInput("06:15", "22:15", 30, 60, 120, 60));
            assertThat(check(offset, "2025-06-16T07:15", "2025-06-16T08:15", NOW)).isEmpty();
            assertThat(check(offset, "2025-06-16T07:00", "2025-06-16T08:00", NOW)).contains(Violation.MISALIGNED);
        }

        @Test
        @DisplayName("duration bounds are inclusive")
        void duration() {
            BookableWindow hourly = BookableWindow.from(new BookableWindowInput("06:00", "22:00", 30, 60, 180, 30));
            assertThat(check(hourly, "2025-06-16T10:00", "2025-06-16T10:30", NOW)).contains(Violation.TOO_SHORT);
            assertThat(check(hourly, "2025-06-16T10:00", "2025-06-16T11:00", NOW)).isEmpty();
            assertThat(check(hourly, "2025-06-16T10:00", "2025-06-16T13:00", NOW)).isEmpty();
            assertThat(check(hourly, "2025-06-16T10:00", "2025-06-16T13:30", NOW)).contains(Violation.TOO_LONG);
        }
    }
}
