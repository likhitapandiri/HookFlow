package com.hookflow.event.service;

import com.hookflow.common.exception.IdempotencyConflictException;
import com.hookflow.event.entity.Event;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

@Service
public class EventIdempotencyService {

    private static final int MAX_KEY_LENGTH = 128;
    private static final String KEY_PATTERN = "^[a-zA-Z0-9._:-]+$";

    private final ObjectMapper objectMapper;

    public EventIdempotencyService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String normalizeKey(String rawKey) {
        if (rawKey == null) {
            return null;
        }
        String trimmed = rawKey.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key must not be blank");
        }
        if (trimmed.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("Idempotency-Key cannot exceed 128 characters");
        }
        if (!trimmed.matches(KEY_PATTERN)) {
            throw new IllegalArgumentException(
                    "Idempotency-Key may only contain letters, digits, '.', '_', ':', and '-'"
            );
        }
        return trimmed;
    }

    public String computeRequestHash(String normalizedEventType, JsonNode payload) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("eventType", normalizedEventType);
        envelope.set("payload", canonicalize(payload));

        String canonicalJson = objectMapper.writeValueAsString(envelope);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", exception);
        }
    }

    public void validateMatchingRequest(Event existingEvent, String incomingRequestHash) {
        String existingHash = existingEvent.getRequestHash();
        if (existingHash != null && !existingHash.equals(incomingRequestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key was already used with a different eventType or payload"
            );
        }
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node == null || node.isNull()) {
            return objectMapper.nullNode();
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                sorted.put(entry.getKey(), canonicalize(entry.getValue()));
            }
            ObjectNode ordered = objectMapper.createObjectNode();
            sorted.forEach(ordered::set);
            return ordered;
        }
        if (node.isArray()) {
            ArrayNode array = objectMapper.createArrayNode();
            for (JsonNode element : node) {
                array.add(canonicalize(element));
            }
            return array;
        }
        return node;
    }
}
