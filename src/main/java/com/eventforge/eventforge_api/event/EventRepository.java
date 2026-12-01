package com.eventforge.eventforge_api.event;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

public interface EventRepository extends JpaRepository<Event, UUID> {

    @Modifying
    @Transactional
    @Query("UPDATE Event e SET e.status = :to WHERE e.id = :id AND e.status IN :from")
    int claim(@Param("id") UUID id,
              @Param("to") EventStatus to,
              @Param("from") List<EventStatus> from);
}