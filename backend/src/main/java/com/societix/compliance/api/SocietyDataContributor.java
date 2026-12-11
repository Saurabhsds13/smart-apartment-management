package com.societix.compliance.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * SPI a module implements to take part in tenant-termination export and deletion (task 36.2;
 * Req 25.9). The termination service invokes each contributor inside an explicit single-society
 * scope (Hibernate filter and RLS GUC armed for {@code societyId}), so implementations only touch
 * that Society's rows. Implementations must preserve records that financial, audit, or legal-hold
 * rules require, and report them as not deleted.
 */
public interface SocietyDataContributor {

    /** Stable section name used as the key in the export, e.g. {@code "grievances"}. */
    String section();

    /** The Society's personal data held by this module, one map per record. */
    List<Map<String, Object>> exportData(UUID societyId);

    /** Deletes this module's deletable personal data of the Society; returns the rows removed. */
    int deleteData(UUID societyId);
}