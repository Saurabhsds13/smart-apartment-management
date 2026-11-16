package com.societix.resident.api;

/** How a resident is associated with a flat (Req 5.1-5.3). Stored lowercase in the database. */
public enum ResidentRelation {
    /** Legal owner of the flat (Req 5.1). */
    OWNER,
    /** Tenant_Resident renting the flat; at most one active per flat (Req 5.2, 5.6). */
    TENANT,
    /** Family_Member under an owner or tenant association (Req 5.3). */
    FAMILY
}
