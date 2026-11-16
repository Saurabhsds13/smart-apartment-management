package com.societix.societyproperty.api;

import java.time.OffsetDateTime;
import java.util.UUID;

/** A building (wing/block) of the current Society, as exposed over the API (Req 4.2). */
public record BuildingView(UUID id, String name, String wing, long flatCount, OffsetDateTime createdAt) {
}
