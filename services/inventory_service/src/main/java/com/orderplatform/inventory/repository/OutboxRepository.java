package com.orderplatform.inventory.repository;

import com.orderplatform.inventory.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/**
 * Repository for transactional outbox rows with non-blocking FOR UPDATE SKIP LOCKED claiming.
 */
public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    @Query(value = """
        SELECT *
          FROM outbox_events
         WHERE published_at IS NULL
         ORDER BY created_at ASC
         LIMIT :batchSize
           FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<OutboxEvent> claimUnpublished(@Param("batchSize") int batchSize);

    long countByPublishedAtIsNull();
}
