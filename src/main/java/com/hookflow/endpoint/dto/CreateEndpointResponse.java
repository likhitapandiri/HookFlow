
package com.hookflow.endpoint.dto;

public record CreateEndpointResponse(
        EndpointResponse endpoint,
        String signingSecret
) {}
