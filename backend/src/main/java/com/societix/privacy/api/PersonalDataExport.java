package com.societix.privacy.api;

import java.util.List;
import java.util.UUID;

import com.societix.identity.api.MemberPersonalData;

/** The personal data held about a member, returned when an access request is fulfilled (Req 25.3). */
public record PersonalDataExport(
        MemberPersonalData.Export identity,
        List<ConsentView> consents,
        List<DataPrincipalRequestView> requests) {

    /** Subject of the export. */
    public UUID userId() {
        return identity.userId();
    }
}