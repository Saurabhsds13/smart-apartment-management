package com.societix.platformadmin.internal;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.societix.platformadmin.api.PlatformAdministrationService;
import com.societix.platformadmin.api.PlatformAdministrationService.PlatformMetricsView;
import com.societix.platformadmin.api.PlatformAdministrationService.SocietySnapshot;
import com.societix.platformadmin.api.SocietyOnboardingService;
import com.societix.platformadmin.api.SocietyOnboardingService.InitialAdmin;
import com.societix.platformadmin.api.SocietyOnboardingService.OnboardedSociety;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Platform-administration endpoint for onboarding a society (task 32.1; Req 4.1, 13.1, 13.2).
 *
 * <p>{@code POST /api/v1/platform/societies} creates a society and its sole initial Society_Admin
 * atomically, returning {@code 201 Created}. Authorization is enforced server-side in
 * {@link SocietyOnboardingService#onboardSociety} against the Permission Matrix
 * ({@code SOCIETY_LIFECYCLE_MANAGE}, platform scope): a non-platform-admin is answered {@code 403}
 * by the global exception handler. Validation failures map to {@code 400} and an admin that cannot
 * be associated maps to {@code 409}.
 *
 * <p>Task 32.2 adds the lifecycle, drill-down, and metrics endpoints, all authorized server-side by
 * {@link PlatformAdministrationService} and all answered {@code 403} for a non-platform-admin:
 * <ul>
 *   <li>{@code POST /{id}/suspend} — suspend a society (blocks sign-in, retains data; Req 13.3);</li>
 *   <li>{@code POST /{id}/reactivate} — reactivate a suspended society (Req 13.4);</li>
 *   <li>{@code GET /{id}?reason=...} — audited cross-society drill-down (Req 13.6, 13.7);</li>
 *   <li>{@code GET /api/v1/platform/metrics} — aggregate platform metrics (Req 13.6, 13.7),
 *       served by {@link PlatformMetricsController}.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/platform/societies")
class PlatformSocietyController {

    private final SocietyOnboardingService onboardingService;
    private final PlatformAdministrationService administrationService;

    PlatformSocietyController(
            SocietyOnboardingService onboardingService,
            PlatformAdministrationService administrationService) {
        this.onboardingService = onboardingService;
        this.administrationService = administrationService;
    }

    /** Initial administrator block of the onboarding request. */
    record AdminRequest(
            @NotBlank @Email @Size(max = 320) String email,
            @NotBlank @Size(max = 200) String fullName) {
    }

    /** Request body: the society name and its single initial administrator. */
    record OnboardRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull @Valid AdminRequest admin) {
    }

    /** Response body for a successful onboarding. */
    record OnboardResponse(
            String societyId,
            String name,
            AdminView admin) {
    }

    /** Administrator summary in the response. */
    record AdminView(String userId, String email, boolean newAccount) {
    }

    /** Request body carrying the operator's reason for a lifecycle action. */
    record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    /** Response body for an audited drill-down into a single society. */
    record SocietyView(String societyId, String name, boolean active) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    OnboardResponse onboard(@Valid @RequestBody OnboardRequest body) {
        OnboardedSociety result = onboardingService.onboardSociety(
                body.name(), new InitialAdmin(body.admin().email(), body.admin().fullName()));
        return new OnboardResponse(
                result.societyId().toString(),
                result.societyName(),
                new AdminView(
                        result.adminUserId().toString(),
                        result.adminEmail(),
                        result.adminNewlyCreated()));
    }

    /** Suspends a society: blocks sign-in while retaining all data (Req 13.3, BR9). */
    @PostMapping("/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void suspend(@PathVariable("id") UUID id, @Valid @RequestBody ReasonRequest body) {
        administrationService.suspendSociety(id, body.reason());
    }

    /** Reactivates a suspended society, restoring sign-in for its users (Req 13.4). */
    @PostMapping("/{id}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reactivate(@PathVariable("id") UUID id, @Valid @RequestBody ReasonRequest body) {
        administrationService.reactivateSociety(id, body.reason());
    }

    /**
     * Audited cross-society drill-down (Req 13.6, 13.7). The reason is a required query parameter;
     * the audit record is written before the society view is returned.
     */
    @GetMapping("/{id}")
    SocietyView drillDown(
            @PathVariable("id") UUID id,
            @RequestParam("reason") String reason) {
        // Non-blank enforcement lives in the service (ValidationException -> 400), so a blank reason
        // is rejected consistently whether supplied here or by the suspend/reactivate bodies.
        SocietySnapshot snapshot = administrationService.drillDownIntoSociety(id, reason);
        return new SocietyView(snapshot.societyId().toString(), snapshot.name(), snapshot.active());
    }
}
