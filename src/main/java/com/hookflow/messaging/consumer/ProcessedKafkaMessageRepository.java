package com.hookflow.messaging.consumer;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ProcessedKafkaMessageRepository extends JpaRepository<ProcessedKafkaMessage, UUID> {
}
