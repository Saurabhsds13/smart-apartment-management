package com.societix.visitor.internal;

import java.util.Locale;

import com.societix.visitor.api.VisitDecision;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link VisitDecision} to the lowercase tokens of ck_visitor_records_decision. */
@Converter
class VisitDecisionConverter implements AttributeConverter<VisitDecision, String> {

    @Override
    public String convertToDatabaseColumn(VisitDecision decision) {
        return decision == null ? null : decision.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public VisitDecision convertToEntityAttribute(String value) {
        return value == null ? null : VisitDecision.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
