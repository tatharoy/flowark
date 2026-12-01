package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.AiSpendMonth;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiSpendMonthRepository extends JpaRepository<AiSpendMonth, Long> {

    Optional<AiSpendMonth> findByOrganizationIdAndMonth(Long organizationId, String month);
}
