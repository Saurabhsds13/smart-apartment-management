package com.societix.facilitybooking.internal;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.NotFoundException;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.facilitybooking.api.ApprovalPolicy;
import com.societix.facilitybooking.api.BookableWindow;
import com.societix.facilitybooking.api.FacilityInput;
import com.societix.facilitybooking.api.FacilityService;
import com.societix.facilitybooking.api.FacilityView;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link FacilityService} (task 29.1; Req 12.1, RD7, 16.3).
 *
 * <p>Order of operations in every method: arm tenant isolation, resolve the actor and authorize at
 * the function level, then touch data. Facilities are always looked up with the server-derived
 * society id, so another Society's facility is not-found (Req 1.7). Writes record an audit entry in
 * the same transaction: {@code FACILITY_CREATED}, {@code FACILITY_UPDATED},
 * {@code FACILITY_DEACTIVATED}, {@code FACILITY_REACTIVATED}.
 */
@Service
class FacilityServiceImpl implements FacilityService {

    private static final String NOT_FOUND = "The requested resource was not found.";

    private final FacilityRepository facilities;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final ObjectMapper objectMapper;

    FacilityServiceImpl(
            FacilityRepository facilities,
            TenantDataScope tenantDataScope,
            TenantContext tenantContext,
            CurrentActor currentActor,
            AuthorizationService authorization,
            AuditService audit,
            ObjectMapper objectMapper) {
        this.facilities = facilities;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ reads

    @Override
    @Transactional(readOnly = true)
    public PageResponse<FacilityView> list(String nameQuery, boolean activeOnly, int page, int size) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        boolean configurer = requireBrowse(actor);
        UUID societyId = tenantContext.currentSocietyId();
        boolean onlyActive = activeOnly || !configurer;
        String q = trimToNull(nameQuery);
        if (q != null && q.length() > MAX_NAME) {
            q = q.substring(0, MAX_NAME);
        }
        PageRequest pageable = PageRequest.of(PageQuery.normalizePage(page), PageQuery.clampSize(size),
                Sort.by("name").and(Sort.by("id")));
        Page<Facility> result;
        if (q == null) {
            result = onlyActive
                    ? facilities.findBySocietyIdAndActiveTrue(societyId, pageable)
                    : facilities.findBySocietyId(societyId, pageable);
        } else {
            result = onlyActive
                    ? facilities.findBySocietyIdAndActiveTrueAndNameContainingIgnoreCase(societyId, q, pageable)
                    : facilities.findBySocietyIdAndNameContainingIgnoreCase(societyId, q, pageable);
        }
        List<FacilityView> views = result.getContent().stream().map(this::toView).toList();
        return PageResponse.of(views, result.getNumber(), result.getSize(), result.getTotalElements());
    }

    @Override
    @Transactional(readOnly = true)
    public FacilityView get(UUID facilityId) {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        boolean configurer = requireBrowse(actor);
        Facility f = requireFacility(tenantContext.currentSocietyId(), facilityId);
        if (!f.isActive() && !configurer) {
            throw new NotFoundException(NOT_FOUND); // inactive facilities are hidden from residents
        }
        return toView(f);
    }

    // ------------------------------------------------------------------ writes

    @Override
    @Transactional
    public FacilityView create(FacilityInput input) {
        Actor actor = enterConfigure();
        UUID societyId = tenantContext.currentSocietyId();
        Valid v = validate(input);
        if (facilities.existsBySocietyIdAndNameIgnoreCase(societyId, v.name())) {
            throw duplicateName();
        }
        Facility f = new Facility(societyId, v.name(), input.approvalPolicy(), v.capacity(),
                BookableWindowCodec.toJson(objectMapper, v.window()));
        try {
            facilities.saveAndFlush(f);
        } catch (DataIntegrityViolationException race) {
            throw duplicateName(); // concurrent create hit ux_facilities_society_name
        }
        record(actor, societyId, "FACILITY_CREATED", f.getId(), null, summary(f, v.window()));
        return toView(f, v.window());
    }

    @Override
    @Transactional
    public FacilityView update(UUID facilityId, FacilityInput input, boolean active) {
        Actor actor = enterConfigure();
        UUID societyId = tenantContext.currentSocietyId();
        Facility f = requireFacility(societyId, facilityId);
        Valid v = validate(input);
        if (facilities.existsBySocietyIdAndNameIgnoreCaseAndIdNot(societyId, v.name(), f.getId())) {
            throw duplicateName();
        }
        BookableWindow oldWindow = windowOf(f);
        Map<String, Object> before = summary(f, oldWindow);
        Map<String, Object> after = summary(v.name(), input.approvalPolicy(), v.capacity(), v.window(), active);
        if (before.equals(after)) {
            return toView(f, oldWindow); // nothing changed: no write, no audit entry
        }
        boolean wasActive = f.isActive();
        f.reconfigure(v.name(), input.approvalPolicy(), v.capacity(),
                BookableWindowCodec.toJson(objectMapper, v.window()), active);
        try {
            facilities.saveAndFlush(f);
        } catch (DataIntegrityViolationException race) {
            throw duplicateName();
        }
        String action = wasActive && !active ? "FACILITY_DEACTIVATED"
                : !wasActive && active ? "FACILITY_REACTIVATED"
                : "FACILITY_UPDATED";
        record(actor, societyId, action, f.getId(), before, after);
        return toView(f, v.window());
    }

    // ------------------------------------------------------------------ validation

    private record Valid(String name, int capacity, BookableWindow window) {
    }

    /** Validates the whole input, reporting every offending field at once. */
    private static Valid validate(FacilityInput in) {
        if (in == null) {
            throw new ValidationException("facility", "required", "Facility settings are required.");
        }
        List<ApiFieldError> errors = new ArrayList<>();
        String name = trimToNull(in.name());
        if (name == null || name.length() > MAX_NAME) {
            errors.add(new ApiFieldError("name", "length", "Must be between 1 and " + MAX_NAME + " characters."));
        }
        if (in.approvalPolicy() == null) {
            errors.add(new ApiFieldError("approvalPolicy", "required", "Choose an approval policy."));
        }
        if (in.capacity() == null) {
            errors.add(new ApiFieldError("capacity", "required", "A capacity is required."));
        } else if (in.capacity() < 1 || in.capacity() > MAX_CAPACITY) {
            errors.add(new ApiFieldError("capacity", "range", "Capacity must be between 1 and " + MAX_CAPACITY + "."));
        }
        BookableWindow window = null;
        try {
            window = BookableWindow.from(in.bookableWindow());
        } catch (ValidationException invalid) {
            errors.addAll(invalid.getFieldErrors());
        }
        if (!errors.isEmpty()) {
            throw new ValidationException("The facility settings are invalid.", errors);
        }
        return new Valid(name, in.capacity(), window);
    }

    // ------------------------------------------------------------------ helpers

    /** Arms isolation and requires FACILITY_CONFIGURE (Society_Admin, Facility_Manager). */
    private Actor enterConfigure() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.FACILITY_CONFIGURE);
        return actor;
    }

    /**
     * Requires a facility or booking grant to browse facilities; returns whether the actor is a
     * configurer (and so also sees inactive facilities).
     */
    private boolean requireBrowse(Actor actor) {
        if (holds(actor, Permission.FACILITY_CONFIGURE)) {
            return true;
        }
        if (holds(actor, Permission.BOOKING_MANAGE) || holds(actor, Permission.BOOKING_VIEW)) {
            return false;
        }
        throw new AuthorizationException();
    }

    private boolean holds(Actor actor, Permission permission) {
        try {
            authorization.checkPermission(actor, permission);
            return true;
        } catch (AuthorizationException denied) {
            return false;
        }
    }

    private Facility requireFacility(UUID societyId, UUID id) {
        if (id == null) {
            throw new NotFoundException(NOT_FOUND);
        }
        return facilities.findBySocietyIdAndId(societyId, id).orElseThrow(() -> new NotFoundException(NOT_FOUND));
    }

    private BookableWindow windowOf(Facility f) {
        return BookableWindowCodec.fromJson(objectMapper, f.getBookableWindow());
    }

    private FacilityView toView(Facility f) {
        return toView(f, windowOf(f));
    }

    private static FacilityView toView(Facility f, BookableWindow window) {
        return new FacilityView(f.getId(), f.getName(), f.getApprovalPolicy(), f.getCapacity(), window,
                f.isActive(), f.getCreatedAt(), f.getUpdatedAt());
    }

    private static Map<String, Object> summary(Facility f, BookableWindow window) {
        return summary(f.getName(), f.getApprovalPolicy(), f.getCapacity(), window, f.isActive());
    }

    private static Map<String, Object> summary(String name, ApprovalPolicy policy, int capacity,
                                               BookableWindow window, boolean active) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("approvalPolicy", policy.code());
        m.put("capacity", capacity);
        m.put("bookableWindow", BookableWindowCodec.toMap(window));
        m.put("active", active);
        return m;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip();
        return t.isEmpty() ? null : t;
    }

    private static ValidationException duplicateName() {
        return new ValidationException("name", "duplicate", "A facility with this name already exists.");
    }

    private void record(Actor actor, UUID societyId, String action, UUID targetId,
                        Map<String, Object> before, Map<String, Object> after) {
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(action)
                .targetType("Facility")
                .targetId(targetId.toString())
                .beforeSummary(json(before))
                .afterSummary(json(after))
                .build());
    }

    private String json(Map<String, Object> value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize audit summary", e);
        }
    }
}
