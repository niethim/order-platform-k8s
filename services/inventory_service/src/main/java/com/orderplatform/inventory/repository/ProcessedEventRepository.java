package com.orderplatform.inventory.repository;

import com.orderplatform.inventory.domain.ProcessedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Repository for idempotent event deduplication records.
 */
public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {
}
