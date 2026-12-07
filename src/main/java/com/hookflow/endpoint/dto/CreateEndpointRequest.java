
package com.hookflow.endpoint.dto;

import jakarta.validation.constraints.*;

public record CreateEndpointRequest(

        @NotBlank
        @Size(max = 2048)
        @Pattern(
                regexp = "^https://.*$",
                message = "Endpoint URL must use HTTPS"
        )
        String url,

        @Size(max = 255)
        String description,

        @Min(1000)
        @Max(30000)
        Integer timeoutMs,

        @NotEmpty
        java.util.List<
                @NotBlank
                @Size(max = 120)
                        String
                > eventTypes
) {}
