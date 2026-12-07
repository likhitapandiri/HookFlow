
package com.hookflow.event.dto;

import tools.jackson.databind.JsonNode;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PublishEventRequest(

        @NotBlank(message = "Event type is required")
        @Size(max = 120, message = "Event type cannot exceed 120 characters")
        @Pattern(
                regexp = "^[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)*$",
                message = "Invalid event type format"
        )
        String eventType,

        @NotNull(message = "Payload is required")
        JsonNode payload

) {

        @AssertTrue(message = "Payload must be a JSON object")
        public boolean isPayloadObject() {
                return payload == null || payload.isObject();
        }
}
