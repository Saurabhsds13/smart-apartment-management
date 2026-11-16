package com.societix.payments.internal;

import java.util.Locale;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link LedgerEntryType} to the lowercase tokens of ck_payment_ledger_entry_type. */
@Converter
class LedgerEntryTypeConverter implements AttributeConverter<LedgerEntryType, String> {

    @Override
    public String convertToDatabaseColumn(LedgerEntryType type) {
        return type == null ? null : type.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public LedgerEntryType convertToEntityAttribute(String value) {
        return value == null ? null : LedgerEntryType.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
