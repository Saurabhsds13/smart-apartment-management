package com.societix.privacy.api;

/**
 * The processing purposes the platform declares in its privacy notice (Req 25.1). A purpose whose
 * ground is {@link LawfulGround#CONSENT} needs a granted consent record before processing (Req 25.2);
 * the others rest on the stated ground and are recorded as such.
 */
public enum ProcessingPurpose {
    ACCOUNT_AND_AUTHENTICATION("Create and secure your account and sign you in.", LawfulGround.CONTRACT),
    RESIDENT_DIRECTORY("Associate you with your flat and show you in the society's resident directory.",
            LawfulGround.CONSENT),
    BILLING_AND_PAYMENTS("Raise invoices and record payments for your flat.", LawfulGround.LEGAL_OBLIGATION),
    VISITOR_MANAGEMENT("Record and approve visitors to your flat.", LawfulGround.LEGITIMATE_USE),
    COMMUNITY_COMMUNICATIONS("Send you announcements and notifications by email or in the app.",
            LawfulGround.CONSENT),
    FACILITY_BOOKING("Manage your bookings of shared facilities.", LawfulGround.CONTRACT);

    private final String description;
    private final LawfulGround defaultGround;

    ProcessingPurpose(String description, LawfulGround defaultGround) {
        this.description = description;
        this.defaultGround = defaultGround;
    }

    public String description() {
        return description;
    }

    public LawfulGround defaultGround() {
        return defaultGround;
    }

    /** @return whether processing for this purpose requires the principal's consent */
    public boolean consentRequired() {
        return defaultGround == LawfulGround.CONSENT;
    }
}