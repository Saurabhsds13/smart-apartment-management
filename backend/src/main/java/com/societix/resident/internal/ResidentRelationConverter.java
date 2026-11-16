package com.societix.resident.internal;

import java.util.Locale;

import com.societix.resident.api.ResidentRelation;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link ResidentRelation} to the lowercase tokens of ck_resident_associations_relation. */
@Converter
class ResidentRelationConverter implements AttributeConverter<ResidentRelation, String> {

    @Override
    public String convertToDatabaseColumn(ResidentRelation relation) {
        return relation == null ? null : relation.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public ResidentRelation convertToEntityAttribute(String value) {
        return value == null ? null : ResidentRelation.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
