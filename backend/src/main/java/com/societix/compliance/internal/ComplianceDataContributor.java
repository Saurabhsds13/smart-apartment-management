package com.societix.compliance.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.compliance.api.SocietyDataContributor;

/**
 * The compliance module's own part of tenant-termination export/deletion (task 36.2; Req 25.9):
 * grievances, children's-data flags, and the Society's breach and processor records. Runs inside the
 * termination service's single-society scope; the society is also bound into every query.
 */
@Component
class ComplianceDataContributor implements SocietyDataContributor {

    static final String SECTION = "compliance";

    private final GrievanceRepository grievances;
    private final ChildDataFlagRepository flags;
    private final BreachRecordRepository breaches;
    private final ProcessorRecordRepository processors;

    ComplianceDataContributor(GrievanceRepository grievances, ChildDataFlagRepository flags,
                              BreachRecordRepository breaches, ProcessorRecordRepository processors) {
        this.grievances = grievances;
        this.flags = flags;
        this.breaches = breaches;
        this.processors = processors;
    }

    @Override
    public String section() {
        return SECTION;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> exportData(UUID societyId) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (Grievance g : grievances.findAllOf(societyId)) {
            Map<String, Object> m = row("grievance", g.getId());
            m.put("raisedByUserId", g.getRaisedByUserId());
            m.put("details", g.getDetails());
            m.put("status", g.getStatus());
            m.put("resolutionNote", g.getResolutionNote());
            m.put("createdAt", g.getCreatedAt());
            rows.add(m);
        }
        for (ChildDataFlag f : flags.findAllOf(societyId)) {
            Map<String, Object> m = row("childDataFlag", f.getId());
            m.put("subjectUserId", f.getSubjectUserId());
            m.put("handling", f.getHandling());
            rows.add(m);
        }
        for (BreachRecord b : breaches.findOfSociety(societyId)) {
            Map<String, Object> m = row("breachRecord", b.getId());
            m.put("detectedAt", b.getDetectedAt());
            m.put("summary", b.getSummary());
            m.put("notifiedAt", b.getNotifiedAt());
            rows.add(m);
        }
        for (ProcessorRecord p : processors.findOfSociety(societyId)) {
            Map<String, Object> m = row("processorRecord", p.getId());
            m.put("vendor", p.getVendor());
            m.put("purpose", p.getPurpose());
            rows.add(m);
        }
        return rows;
    }

    @Override
    @Transactional
    public int deleteData(UUID societyId) {
        return grievances.deleteAllOf(societyId)
                + flags.deleteAllOf(societyId)
                + breaches.deleteAllOf(societyId)
                + processors.deleteAllOf(societyId);
    }

    private static Map<String, Object> row(String type, UUID id) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("id", id);
        return m;
    }
}