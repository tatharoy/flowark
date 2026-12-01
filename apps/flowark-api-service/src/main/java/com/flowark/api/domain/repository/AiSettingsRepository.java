package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.AiSettings;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiSettingsRepository extends JpaRepository<AiSettings, Long> {

    Optional<AiSettings> findByOrganizationId(Long organizationId);
}
