package com.societix.onboarding.internal;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.audit.api.AuditEntry;
import com.societix.audit.api.AuditService;
import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.ApiFieldError;
import com.societix.common.api.PageQuery;
import com.societix.common.api.PageResponse;
import com.societix.common.api.ValidationException;
import com.societix.identity.api.MemberEmailLookup;
import com.societix.onboarding.api.ImportBatchView;
import com.societix.onboarding.api.ImportKind;
import com.societix.onboarding.api.ImportLimits;
import com.societix.onboarding.api.ImportReport;
import com.societix.onboarding.api.ImportReport.RowError;
import com.societix.onboarding.api.ImportResult;
import com.societix.onboarding.api.OnboardingProgress;
import com.societix.onboarding.api.OnboardingProgress.Step;
import com.societix.onboarding.api.OnboardingService;
import com.societix.resident.api.ResidentRelation;
import com.societix.resident.api.ResidentService;
import com.societix.resident.api.ResidentView;
import com.societix.societyproperty.api.BuildingView;
import com.societix.societyproperty.api.FlatView;
import com.societix.societyproperty.api.PropertyStructureService;
import com.societix.tenancy.api.TenantContext;
import com.societix.tenancy.api.TenantDataScope;

/**
 * Default {@link OnboardingService} (task 39.2; Req 4.1, 13.1). Arms tenant isolation, authorizes
 * server-side per import kind, and writes only through {@link PropertyStructureService} and
 * {@link ResidentService}, which authorize, validate, and audit each record themselves. The commit
 * is one transaction: any failure rolls back every record and the batch row.
 */
@Service
class OnboardingServiceImpl implements OnboardingService {

    static final String BATCH_COMMITTED = "IMPORT_COMMITTED";
    private static final String KEY_SEP = "\u0001";
    private static final String FORMULA_PREFIXES = "=+-@\t\r";
    private static final Pattern FLOOR = Pattern.compile("-?\\d{1,3}");
    private static final Pattern AREA = Pattern.compile("\\d{1,8}(\\.\\d{1,2})?");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final int MAX_COMMIT_ERRORS = 20;

    private static final List<String> FLAT_REQUIRED = List.of("building", "flat");
    private static final List<String> FLAT_OPTIONAL = List.of("wing", "floor", "area_sq_ft");
    private static final List<String> RESIDENT_REQUIRED = List.of("building", "flat", "email", "relation");

    private final PropertyStructureService property;
    private final ResidentService residents;
    private final MemberEmailLookup emailLookup;
    private final ImportBatchRepository batches;
    private final TenantDataScope tenantDataScope;
    private final TenantContext tenantContext;
    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final AuditService audit;
    private final Clock clock;

    OnboardingServiceImpl(PropertyStructureService property, ResidentService residents,
                          MemberEmailLookup emailLookup, ImportBatchRepository batches,
                          TenantDataScope tenantDataScope, TenantContext tenantContext,
                          CurrentActor currentActor, AuthorizationService authorization,
                          AuditService audit, Clock clock) {
        this.property = property;
        this.residents = residents;
        this.emailLookup = emailLookup;
        this.batches = batches;
        this.tenantDataScope = tenantDataScope;
        this.tenantContext = tenantContext;
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ checklist and history

    @Override
    @Transactional(readOnly = true)
    public OnboardingProgress progress() {
        tenantDataScope.activate();
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PROPERTY_STRUCTURE_MANAGE);
        long buildingCount = property.listBuildings(null, 0, 1).totalElements();
        long flatCount = property.listAllFlats().size();
        List<Step> steps = new ArrayList<>(List.of(
                new Step(OnboardingProgress.BUILDINGS, buildingCount > 0, buildingCount),
                new Step(OnboardingProgress.FLATS, flatCount > 0, flatCount)));
        // The resident step is shown only to actors who may see residents (Facility_Manager may not).
        if (mayManageResidents(actor)) {
            long residentCount = residents.directory(null, 0, 1).totalElements();
            steps.add(new Step(OnboardingProgress.RESIDENTS, residentCount > 0, residentCount));
        }
        return new OnboardingProgress(List.copyOf(steps), steps.stream().allMatch(Step::done));
    }

    private boolean mayManageResidents(Actor actor) {
        try {
            authorization.checkPermission(actor, Permission.RESIDENT_MANAGE);
            return true;
        } catch (com.societix.authorization.api.AuthorizationException denied) {
            return false;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<ImportBatchView> history() {
        tenantDataScope.activate();
        authorization.checkPermission(currentActor.require(), Permission.PROPERTY_STRUCTURE_MANAGE);
        return batches.findAllOf(tenantContext.currentSocietyId()).stream()
                .map(b -> new ImportBatchView(b.getId(), b.getKind(), b.getTotalRows(), b.getCreatedBuildings(),
                        b.getCreatedRecords(), b.getImportedByUserId(), b.getCreatedAt()))
                .toList();
    }

    // ------------------------------------------------------------------ preview and commit

    @Override
    @Transactional(readOnly = true)
    public ImportReport preview(ImportKind kind, String filename, String contentType, byte[] content) {
        tenantDataScope.activate();
        authorize(kind);
        checkFile(kind, filename, contentType, content);
        CsvParser.Table table = CsvParser.parse(content);
        return kind == ImportKind.FLATS ? planFlats(table).report() : planResidents(table).report();
    }

    @Override
    @Transactional
    public ImportResult commit(ImportKind kind, String filename, String contentType, byte[] content) {
        tenantDataScope.activate();
        Actor actor = authorize(kind);
        checkFile(kind, filename, contentType, content);
        CsvParser.Table table = CsvParser.parse(content);
        UUID societyId = tenantContext.currentSocietyId();
        int createdBuildings = 0;
        int createdRecords = 0;
        if (kind == ImportKind.FLATS) {
            FlatsPlan plan = planFlats(table);
            requireCommittable(plan.report());
            Map<String, UUID> buildingIds = new HashMap<>(plan.existingBuildingIds());
            for (Map.Entry<String, String[]> nb : plan.newBuildings().entrySet()) {
                BuildingView created = property.createBuilding(nb.getValue()[0], nb.getValue()[1]);
                buildingIds.put(nb.getKey(), created.id());
                createdBuildings++;
            }
            for (FlatRow row : plan.rows()) {
                property.createFlat(buildingIds.get(row.buildingKey()), row.identifier(), row.floor(), row.area());
                createdRecords++;
            }
        } else {
            ResidentsPlan plan = planResidents(table);
            requireCommittable(plan.report());
            for (ResidentRow row : plan.rows()) {
                residents.addResident(row.flatId(), row.userId(), row.relation(), null);
                createdRecords++;
            }
        }
        int total = table.rows().size();
        ImportBatch batch = batches.saveAndFlush(new ImportBatch(societyId, kind, total, createdBuildings,
                createdRecords, actor.userId(), OffsetDateTime.now(clock)));
        // Counts only: the file content and the people in it never reach the audit trail.
        audit.record(AuditEntry.builder()
                .societyId(societyId)
                .actorUserId(actor.userId())
                .action(BATCH_COMMITTED)
                .targetType("ImportBatch")
                .targetId(batch.getId().toString())
                .afterSummary("{\"kind\":\"" + kind + "\",\"rows\":" + total + ",\"buildings\":"
                        + createdBuildings + ",\"records\":" + createdRecords + "}")
                .build());
        return new ImportResult(batch.getId(), kind, total, createdBuildings, createdRecords);
    }

    private Actor authorize(ImportKind kind) {
        Actor actor = currentActor.require();
        if (kind == null) {
            throw new ValidationException("kind", "required", "Choose what the file contains.");
        }
        authorization.checkPermission(actor,
                kind == ImportKind.FLATS ? Permission.PROPERTY_STRUCTURE_MANAGE : Permission.RESIDENT_MANAGE);
        return actor;
    }

    private static void requireCommittable(ImportReport report) {
        if (report.totalRows() == 0) {
            throw new ValidationException("file", "no-rows", "The file has no data rows.");
        }
        if (!report.committable()) {
            List<ApiFieldError> errors = report.errors().stream().limit(MAX_COMMIT_ERRORS)
                    .map(e -> new ApiFieldError("row" + e.row() + "." + e.column(), e.code(), e.message()))
                    .toList();
            throw new ValidationException("The file has errors. Fix them and preview again.", errors);
        }
    }

    /** Upload limits: presence, size, extension, and content type. The filename is never echoed. */
    private static void checkFile(ImportKind kind, String filename, String contentType, byte[] content) {
        if (content == null || content.length == 0) {
            throw new ValidationException("file", "empty", "Choose a CSV file to upload.");
        }
        if (content.length > ImportLimits.MAX_BYTES) {
            throw new ValidationException("file", "too-large", "The file must be at most 1 MB.");
        }
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new ValidationException("file", "type", "Upload a .csv file.");
        }
        if (contentType != null && !contentType.isBlank()) {
            String base = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
            if (!ImportLimits.ALLOWED_CONTENT_TYPES.contains(base)) {
                throw new ValidationException("file", "type", "Upload a .csv file.");
            }
        }
    }

    // ------------------------------------------------------------------ FLATS

    private record FlatRow(String buildingKey, String buildingName, String identifier, Integer floor,
                           BigDecimal area) {
    }

    private record FlatsPlan(ImportReport report, Map<String, String[]> newBuildings, List<FlatRow> rows,
                             Map<String, UUID> existingBuildingIds) {
    }

    private FlatsPlan planFlats(CsvParser.Table table) {
        Map<String, Integer> col = columns(table.header(), FLAT_REQUIRED, FLAT_OPTIONAL);
        Map<String, UUID> buildingIds = new HashMap<>();
        for (BuildingView b : allBuildings()) {
            buildingIds.put(key(b.name()), b.id());
        }
        Set<String> existingFlats = new HashSet<>();
        for (FlatView f : property.listAllFlats()) {
            existingFlats.add(key(f.buildingName()) + KEY_SEP + key(f.identifier()));
        }
        Errors errors = new Errors();
        Map<String, String[]> newBuildings = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        List<FlatRow> valid = new ArrayList<>();
        for (CsvParser.Row row : table.rows()) {
            int before = errors.size();
            if (row.cells().size() != table.header().size()) {
                errors.add(row.line(), "row", "column-count", "The row has the wrong number of columns.");
                continue;
            }
            String building = text(errors, row, col, "building", 100, true);
            String flat = text(errors, row, col, "flat", 50, true);
            String wing = text(errors, row, col, "wing", 50, false);
            Integer floor = floor(errors, row, col);
            BigDecimal area = area(errors, row, col);
            if (building != null && flat != null) {
                String flatKey = key(building) + KEY_SEP + key(flat);
                if (existingFlats.contains(flatKey)) {
                    errors.add(row.line(), "flat", "duplicate", "This flat already exists in the building.");
                } else if (!seen.add(flatKey)) {
                    errors.add(row.line(), "flat", "duplicate-in-file", "This flat appears more than once in the file.");
                }
            }
            if (errors.size() > before) {
                continue;
            }
            String bKey = key(building);
            if (!buildingIds.containsKey(bKey)) {
                newBuildings.putIfAbsent(bKey, new String[] {building, wing});
            }
            valid.add(new FlatRow(bKey, building, flat, floor, area));
        }
        // A building named only by rows that failed validation must not be created.
        Set<String> usedKeys = new HashSet<>();
        valid.forEach(r -> usedKeys.add(r.buildingKey()));
        newBuildings.keySet().removeIf(k -> !usedKeys.contains(k));
        ImportReport report = errors.report(ImportKind.FLATS, table.rows().size(), newBuildings.size(), valid.size());
        return new FlatsPlan(report, newBuildings, valid, buildingIds);
    }

    private List<BuildingView> allBuildings() {
        List<BuildingView> all = new ArrayList<>();
        int page = 0;
        while (true) {
            PageResponse<BuildingView> result = property.listBuildings(null, page, PageQuery.MAX_SIZE);
            all.addAll(result.content());
            page++;
            if (result.content().isEmpty() || page >= result.totalPages()) {
                return all;
            }
        }
    }

    private static Integer floor(Errors errors, CsvParser.Row row, Map<String, Integer> col) {
        String raw = cell(row, col, "floor");
        if (raw.isEmpty()) {
            return null;
        }
        if (!FLOOR.matcher(raw).matches()) {
            errors.add(row.line(), "floor", "invalid", "Floor must be a whole number from -5 to 300.");
            return null;
        }
        int v = Integer.parseInt(raw);
        if (v < -5 || v > 300) {
            errors.add(row.line(), "floor", "range", "Floor must be a whole number from -5 to 300.");
            return null;
        }
        return v;
    }

    private static BigDecimal area(Errors errors, CsvParser.Row row, Map<String, Integer> col) {
        String raw = cell(row, col, "area_sq_ft");
        if (raw.isEmpty()) {
            return null;
        }
        if (!AREA.matcher(raw).matches() || new BigDecimal(raw).signum() <= 0) {
            errors.add(row.line(), "area_sq_ft", "invalid", "Area must be a positive number with up to 2 decimals.");
            return null;
        }
        return new BigDecimal(raw);
    }

    // ------------------------------------------------------------------ RESIDENTS

    private record Candidate(int line, FlatView flat, String email, ResidentRelation relation) {
    }

    private record ResidentRow(UUID flatId, UUID userId, ResidentRelation relation) {
    }

    private record ResidentsPlan(ImportReport report, List<ResidentRow> rows) {
    }

    private ResidentsPlan planResidents(CsvParser.Table table) {
        Map<String, Integer> col = columns(table.header(), RESIDENT_REQUIRED, List.of());
        Map<String, FlatView> flatsByKey = new HashMap<>();
        for (FlatView f : property.listAllFlats()) {
            flatsByKey.put(key(f.buildingName()) + KEY_SEP + key(f.identifier()), f);
        }
        Errors errors = new Errors();
        List<Candidate> candidates = new ArrayList<>();
        for (CsvParser.Row row : table.rows()) {
            int before = errors.size();
            if (row.cells().size() != table.header().size()) {
                errors.add(row.line(), "row", "column-count", "The row has the wrong number of columns.");
                continue;
            }
            String building = text(errors, row, col, "building", 100, true);
            String flat = text(errors, row, col, "flat", 50, true);
            String email = text(errors, row, col, "email", 254, true);
            String relationText = text(errors, row, col, "relation", 20, true);
            FlatView flatView = null;
            if (building != null && flat != null) {
                flatView = flatsByKey.get(key(building) + KEY_SEP + key(flat));
                if (flatView == null) {
                    errors.add(row.line(), "flat", "flat-not-found", "No such flat exists. Import the flats first.");
                }
            }
            if (email != null && !EMAIL.matcher(email).matches()) {
                errors.add(row.line(), "email", "invalid", "Enter a valid email address.");
                email = null;
            }
            ResidentRelation relation = null;
            if (relationText != null) {
                String r = relationText.toUpperCase(Locale.ROOT);
                if (r.equals("OWNER")) {
                    relation = ResidentRelation.OWNER;
                } else if (r.equals("TENANT")) {
                    relation = ResidentRelation.TENANT;
                } else {
                    errors.add(row.line(), "relation", "invalid", "Relation must be OWNER or TENANT.");
                }
            }
            if (errors.size() > before) {
                continue;
            }
            candidates.add(new Candidate(row.line(), flatView, email.toLowerCase(Locale.ROOT), relation));
        }
        Map<String, UUID> members = emailLookup.activeMembersByEmail(tenantContext.currentSocietyId(),
                candidates.stream().map(Candidate::email).collect(java.util.stream.Collectors.toSet()));
        Map<UUID, List<ResidentView>> activeByFlat = new HashMap<>();
        Set<String> seenPairs = new HashSet<>();
        Set<UUID> tenantFlatsInFile = new HashSet<>();
        List<ResidentRow> valid = new ArrayList<>();
        for (Candidate c : candidates) {
            UUID userId = members.get(c.email());
            if (userId == null) {
                errors.add(c.line(), "email", "not-a-member",
                        "No active member of this society has this email. Invite them first.");
                continue;
            }
            List<ResidentView> active = activeByFlat.computeIfAbsent(c.flat().id(),
                    id -> residents.listFlatResidents(id, false));
            boolean already = active.stream().anyMatch(r -> userId.equals(r.userId()));
            if (already || !seenPairs.add(c.flat().id() + KEY_SEP + userId)) {
                errors.add(c.line(), "email", "already-associated", "This person is already associated with the flat.");
                continue;
            }
            if (c.relation() == ResidentRelation.TENANT) {
                boolean tenantExists = active.stream().anyMatch(r -> r.relation() == ResidentRelation.TENANT);
                if (tenantExists || !tenantFlatsInFile.add(c.flat().id())) {
                    errors.add(c.line(), "relation", "tenant-exists", "The flat already has a tenant.");
                    continue;
                }
            }
            valid.add(new ResidentRow(c.flat().id(), userId, c.relation()));
        }
        ImportReport report = errors.report(ImportKind.RESIDENTS, table.rows().size(), 0, valid.size());
        return new ResidentsPlan(report, valid);
    }

    // ------------------------------------------------------------------ shared parsing helpers

    private static Map<String, Integer> columns(List<String> header, List<String> required, List<String> optional) {
        Map<String, Integer> col = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String h = header.get(i);
            if (!required.contains(h) && !optional.contains(h)) {
                throw new ValidationException("file", "unknown-column", "The header has an unrecognised column.");
            }
            if (col.put(h, i) != null) {
                throw new ValidationException("file", "duplicate-column", "The header repeats a column.");
            }
        }
        for (String r : required) {
            if (!col.containsKey(r)) {
                throw new ValidationException("file", "missing-column", "The header is missing the column '" + r + "'.");
            }
        }
        return col;
    }

    private static String cell(CsvParser.Row row, Map<String, Integer> col, String name) {
        Integer i = col.get(name);
        if (i == null || i >= row.cells().size()) {
            return "";
        }
        return row.cells().get(i).strip();
    }

    /**
     * Reads a text cell. Cells that start with a spreadsheet formula character are rejected so the
     * stored value can never become a formula when later exported to CSV.
     */
    private static String text(Errors errors, CsvParser.Row row, Map<String, Integer> col, String name,
                               int max, boolean required) {
        Integer i = col.get(name);
        String raw = i == null || i >= row.cells().size() ? "" : row.cells().get(i);
        String v = raw.strip();
        if (v.isEmpty()) {
            if (required) {
                errors.add(row.line(), name, "required", "A value is required.");
            }
            return null;
        }
        if (FORMULA_PREFIXES.indexOf(raw.charAt(0)) >= 0 || FORMULA_PREFIXES.indexOf(v.charAt(0)) >= 0) {
            errors.add(row.line(), name, "formula", "Values must not start with =, +, - or @.");
            return null;
        }
        if (v.length() > max) {
            errors.add(row.line(), name, "length", "Use at most " + max + " characters.");
            return null;
        }
        return v;
    }

    private static String key(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    /** Collects row errors. Messages never echo cell values. */
    private static final class Errors {
        private final List<RowError> list = new ArrayList<>();

        void add(int row, String column, String code, String message) {
            list.add(new RowError(row, column, code, message));
        }

        int size() {
            return list.size();
        }

        ImportReport report(ImportKind kind, int totalRows, int newBuildings, int validRows) {
            List<RowError> sorted = list.stream().sorted(Comparator.comparingInt(RowError::row)).toList();
            boolean truncated = sorted.size() > ImportLimits.MAX_REPORTED_ERRORS;
            List<RowError> shown = truncated ? sorted.subList(0, ImportLimits.MAX_REPORTED_ERRORS) : sorted;
            return new ImportReport(kind, totalRows, validRows, List.copyOf(shown), truncated, newBuildings,
                    validRows);
        }
    }
}