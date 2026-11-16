package com.societix.tenancy.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.societix.tenancy.api.SocietyDirectory;
import com.societix.tenancy.api.SocietySummary;

/** {@link SocietyDirectory} backed by the platform-level {@code societies} table. */
@Service
class DefaultSocietyDirectory implements SocietyDirectory {

    private final SocietyRepository societyRepository;

    DefaultSocietyDirectory(SocietyRepository societyRepository) {
        this.societyRepository = societyRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SocietySummary> findById(UUID societyId) {
        if (societyId == null) {
            return Optional.empty();
        }
        return societyRepository.findById(societyId)
                .map(s -> new SocietySummary(s.getId(), s.getName(), s.getStatus() == SocietyStatus.active));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findActiveSocietyIds() {
        return societyRepository.findIdsByStatus(SocietyStatus.active);
    }
}
