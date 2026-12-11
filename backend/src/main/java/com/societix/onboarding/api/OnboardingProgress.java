package com.societix.onboarding.api;

import java.util.List;

/** The guided onboarding checklist of the current Society. */
public record OnboardingProgress(List<Step> steps, boolean complete) {

    /** Stable step keys, in recommended order. */
    public static final String BUILDINGS = "buildings";
    public static final String FLATS = "flats";
    public static final String RESIDENTS = "residents";

    /**
     * @param key one of the constants above
     * @param done whether at least one record exists
     * @param count how many records exist
     */
    public record Step(String key, boolean done, long count) {
    }
}