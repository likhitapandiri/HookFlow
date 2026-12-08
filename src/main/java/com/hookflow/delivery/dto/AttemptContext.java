package com.hookflow.delivery.dto;

import java.util.UUID;

public record AttemptContext(
        UUID attemptId,
        int attemptNumber
) {
}