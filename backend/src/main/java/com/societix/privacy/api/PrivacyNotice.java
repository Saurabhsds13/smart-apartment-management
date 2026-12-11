package com.societix.privacy.api;

import java.util.List;

/** The privacy notice shown to a data principal, with the processing purposes it declares (Req 25.1). */
public record PrivacyNotice(String version, String summary, List<PurposeInfo> purposes) {

    /** Current notice version recorded with every consent. */
    public static final String CURRENT_VERSION = "2024-01";

    /** One declared purpose. */
    public record PurposeInfo(ProcessingPurpose purpose, String description, LawfulGround lawfulGround,
                              boolean consentRequired) {
    }

    /** @return the notice currently in force */
    public static PrivacyNotice current() {
        List<PurposeInfo> list = java.util.Arrays.stream(ProcessingPurpose.values())
                .map(p -> new PurposeInfo(p, p.description(), p.defaultGround(), p.consentRequired()))
                .toList();
        return new PrivacyNotice(CURRENT_VERSION,
                "Societix collects your name and email, and flat, billing, visitor and booking details, "
                        + "only for the purposes listed here. You can ask to see, correct, or erase your data.",
                list);
    }
}