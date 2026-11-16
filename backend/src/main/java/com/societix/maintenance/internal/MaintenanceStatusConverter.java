package com.societix.maintenance.internal;

import java.util.Locale;

import com.societix.maintenance.api.MaintenanceStatus;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Maps {@link MaintenanceStatus} to the lowercase tokens of ck_maintenance_requests_status. */
@Converter
class MaintenanceStatusConverter implements AttributeConverter<MaintenanceStatus, String> {

    @Override
    public String convertToDatabaseColumn(MaintenanceStatus status) {
        return status == null ? null : status.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public MaintenanceStatus convertToEntityAttribute(String value) {
        return value == null ? null : MaintenanceStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
