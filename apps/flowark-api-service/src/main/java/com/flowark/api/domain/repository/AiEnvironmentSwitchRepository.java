package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.AiEnvironmentSwitch;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiEnvironmentSwitchRepository extends JpaRepository<AiEnvironmentSwitch, Long> {

    List<AiEnvironmentSwitch> findByOrganizationId(Long organizationId);

    Optional<AiEnvironmentSwitch> findByOrganizationIdAndEnvironmentId(Long organizationId, Long environmentId);
}
