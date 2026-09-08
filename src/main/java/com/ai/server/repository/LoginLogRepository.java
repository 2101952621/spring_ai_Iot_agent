package com.ai.server.repository;

import com.ai.server.model.entity.LoginLogEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;


@Repository
public interface LoginLogRepository extends JpaRepository<LoginLogEntity, Long> {

    Page<LoginLogEntity> findByUserIdOrderByLoginTimeDesc(UUID userId, Pageable pageable);

    Page<LoginLogEntity> findAllByOrderByLoginTimeDesc(Pageable pageable);
}
