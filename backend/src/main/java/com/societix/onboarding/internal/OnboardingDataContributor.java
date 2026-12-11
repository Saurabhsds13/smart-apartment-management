package com.societix.onboarding.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.societix.compliance.api.SocietyDataContributor;

/** The onboarding module's part of tenant-termination export/deletion (Req 25.9): import history. */
@Component
class OnboardingDataContributor implements SocietyDataContributor {

    private final ImportBatchRepository batches;

    OnboardingDataContributor(ImportBatchRepository batches) {
        this.batches = batches;
    }

    @Override
    public String section() {
        return "onboarding";
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> exportData(UUID societyId) {
        return batches.findAllOf(societyId).stream().map(b -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", "importBatch");
            m.put("id", b.getId());
            m.put("kind", b.getKind());
            m.put("totalRows", b.getTotalRows());
            m.put("createdBuildings", b.getCreatedBuildings());
            m.put("createdRecords", b.getCreatedRecords());
            m.put("importedByUserId", b.getImportedByUserId());
            m.put("createdAt", b.getCreatedAt());
            return m;
        }).toList();
    }

    @Override
    @Transactional
    public int deleteData(UUID societyId) {
        return batches.deleteAllOf(societyId);
    }
}