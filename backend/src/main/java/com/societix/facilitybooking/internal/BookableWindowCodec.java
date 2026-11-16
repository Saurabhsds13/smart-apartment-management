package com.societix.facilitybooking.internal;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.BookableWindowInput;

/**
 * Converts a {@link BookableWindow} to and from the {@code facilities.bookable_window} JSON object.
 * Times are written as {@code "HH:mm"} strings and integers as JSON numbers, independent of the
 * ObjectMapper's java.time configuration. Reading re-validates through {@link BookableWindow#from},
 * so a malformed stored value fails loudly instead of yielding an invalid window.
 */
final class BookableWindowCodec {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private BookableWindowCodec() {
    }

    static String toJson(ObjectMapper mapper, BookableWindow w) {
        try {
            return mapper.writeValueAsString(toMap(w));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize bookable window", e);
        }
    }

    static Map<String, Object> toMap(BookableWindow w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("openTime", format(w.openTime()));
        m.put("closeTime", format(w.closeTime()));
        m.put("maxAdvanceDays", w.maxAdvanceDays());
        m.put("minDurationMinutes", w.minDurationMinutes());
        m.put("maxDurationMinutes", w.maxDurationMinutes());
        m.put("slotMinutes", w.slotMinutes());
        return m;
    }

    static BookableWindow fromJson(ObjectMapper mapper, String json) {
        try {
            JsonNode n = mapper.readTree(json);
            if (n == null || !n.isObject()) {
                throw new IllegalStateException("Stored bookable window is not a JSON object");
            }
            return BookableWindow.from(new BookableWindowInput(
                    text(n, "openTime"), text(n, "closeTime"),
                    integer(n, "maxAdvanceDays"), integer(n, "minDurationMinutes"),
                    integer(n, "maxDurationMinutes"), integer(n, "slotMinutes")));
        } catch (JsonProcessingException | ValidationException e) {
            throw new IllegalStateException("Stored bookable window is invalid", e);
        }
    }

    private static String format(LocalTime t) {
        return t.format(HH_MM);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || !v.isTextual() ? null : v.asText();
    }

    private static Integer integer(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || !v.canConvertToInt() || !v.isIntegralNumber() ? null : v.intValue();
    }
}
