package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.AiConnector;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiConnectorRepository extends JpaRepository<AiConnector, Long> {

    List<AiConnector> findByOrganizationId(Long organizationId);

    Optional<AiConnector> findByOrganizationIdAndToolId(Long organizationId, Long toolId);
}
