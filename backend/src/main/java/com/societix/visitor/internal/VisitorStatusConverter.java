package com.societix.visitor.internal;

import java.util.Locale;

import com.societix.visitor.api.VisitorStatus;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link VisitorStatus} to the lowercase tokens of ck_visitor_records_status. */
@Converter
class VisitorStatusConverter implements AttributeConverter<VisitorStatus, String> {

    @Override
    public String convertToDatabaseColumn(VisitorStatus status) {
        return status == null ? null : status.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public VisitorStatus convertToEntityAttribute(String value) {
        return value == null ? null : VisitorStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
