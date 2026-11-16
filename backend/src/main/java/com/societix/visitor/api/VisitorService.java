package com.societix.visitor.api;

import java.util.UUID;

import com.societix.common.api.PageResponse;

/**
 * Visitor entries, exits, and the visitor log of the CURRENT Society (task 27.1; Req 10.1-10.7).
 *
 * <p>The Society always comes from the server-derived Tenant_Context; no method takes a society
 * id. Entry and exit times are recorded from the server clock, never from the caller. Every
 * create/update writes an audit record in the same transaction (Req 10.7).
 *
 * <p><strong>Approval coordination (task 27.2; Req 11.1-11.4).</strong> A flat-linked entry
 * creates one in-app notification per distinct active resident of that flat inside the entry's
 * transaction; in-app notifications are visible to the recipient as soon as that transaction
 * commits, which satisfies the 5-second bound of Req 11.1 (no queue or scheduler in between). An
 * entry without a flat notifies nobody. A resident of the flat then records a single, final
 * decision via {@link #decide}.
 */
public interface VisitorService {

    /** Maximum visitor name length in characters (Req 10.1). */
    int MAX_NAME = 100;

    /** Maximum contact length in characters (Req 10.1). */
    int MAX_CONTACT = 20;

    /**
     * Records a visitor entry with status INSIDE (Req 10.1). The name is trimmed and must be 1-100
     * characters; the contact is optional (blank means none) and at most 20 characters after
     * trimming (Req 10.2). {@code flatId}, when given, must be a flat of the current Society
     * (Req 10.3). Any invalid input yields a validation error and creates nothing.
     */
    VisitorRecordView recordEntry(String visitorName, String contact, UUID flatId);

    /**
     * Records the exit of the visitor of record {@code visitorRecordId} (Req 10.4). A record that
     * does not exist in the current Society is not-found; a record that is no longer INSIDE is a
     * conflict ("no matching open entry"). Neither case changes or creates any record (Req 10.5).
     */
    VisitorRecordView recordExit(UUID visitorRecordId);

    /**
     * Records a resident's approve/deny decision on the visit {@code visitorRecordId} with the
     * server time and the deciding user (Req 11.2). Order of checks, each leaving the record
     * unchanged when it fails:
     * <ol>
     *   <li>the actor needs the visit-decision permission (Owner / Tenant, FLAT scope);</li>
     *   <li>a record that does not exist in the current Society is not-found;</li>
     *   <li>the actor must be actively associated with the record's flat; a record without a flat
     *       has no targeted flat, so nobody is associated with it (authorization error, Req 11.4);</li>
     *   <li>a record that already has a decision is a conflict and keeps its original decision
     *       (Req 11.3); a simultaneous second decision loses the optimistic-lock race the same way;</li>
     *   <li>a visitor who has already exited can no longer be decided on (conflict).</li>
     * </ol>
     * A missing {@code decision} is a validation error.
     */
    VisitorRecordView decide(UUID visitorRecordId, VisitDecision decision);

    /**
     * One record visible to the actor (not-found otherwise). Staff with the visitor-log grant see
     * per their log scope; residents who may decide visits (and lack the log grant) see only the
     * records of flats they are actively associated with, so they can review a visit to decide it.
     */
    VisitorRecordView get(UUID visitorRecordId);

    /** The visitor log visible to the actor, newest entry first (Req 10.6). */
    PageResponse<VisitorRecordView> log(VisitorLogFilter filter, int page, int size);
}
