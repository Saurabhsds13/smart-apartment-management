package com.societix.facilitybooking.internal;

import java.util.Locale;

import com.societix.facilitybooking.api.BookingStatus;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link BookingStatus} to the lowercase tokens of ck_bookings_status (e.g. {@code no_show}). */
@Converter
class BookingStatusConverter implements AttributeConverter<BookingStatus, String> {

    @Override
    public String convertToDatabaseColumn(BookingStatus status) {
        return status == null ? null : status.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public BookingStatus convertToEntityAttribute(String value) {
        return value == null ? null : BookingStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
