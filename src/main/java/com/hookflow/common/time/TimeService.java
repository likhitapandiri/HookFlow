package com.hookflow.common.time;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Service;

@Service
public class TimeService {

    private final Clock clock;

    public TimeService(Clock clock) {
        this.clock = clock;
    }

    public Instant now() {
        return Instant.now(clock);
    }
}