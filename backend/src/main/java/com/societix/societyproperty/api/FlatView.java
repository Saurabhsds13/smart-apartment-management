package com.societix.societyproperty.api;

import java.math.BigDecimal;
import java.util.UUID;

/** A flat (unit) of the current Society, as exposed over the API (Req 4.3). */
public record FlatView(
        UUID id, UUID buildingId, String buildingName, String identifier, Integer floor, BigDecimal areaSqFt) {
}
