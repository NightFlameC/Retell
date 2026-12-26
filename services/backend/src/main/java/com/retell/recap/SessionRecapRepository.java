package com.retell.recap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SessionRecapRepository extends JpaRepository<SessionRecap, UUID> {
    Optional<SessionRecap> findByJobId(UUID jobId);
    void deleteByJobId(UUID jobId);
}
