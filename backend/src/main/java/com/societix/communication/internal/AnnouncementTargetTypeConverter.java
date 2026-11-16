package com.societix.communication.internal;

import java.util.Locale;

import com.societix.communication.api.AnnouncementTargetType;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link AnnouncementTargetType} to the lowercase tokens of ck_announcements_target_type. */
@Converter
class AnnouncementTargetTypeConverter implements AttributeConverter<AnnouncementTargetType, String> {

    @Override
    public String convertToDatabaseColumn(AnnouncementTargetType type) {
        return type == null ? null : type.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public AnnouncementTargetType convertToEntityAttribute(String value) {
        return value == null ? null : AnnouncementTargetType.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
