package com.hookflow.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApiKeyGeneratorTest {

    private final ApiKeyGenerator generator = new ApiKeyGenerator();

    @Test
    void generateProducesValidFormatAndSha256Hash() {
        ApiKeyGenerator.GeneratedApiKey generated = generator.generate();

        assertThat(generated.keyId()).isNotBlank();
        assertThat(generated.secret()).isNotBlank();
        assertThat(generated.rawKey())
                .isEqualTo("hf_live_" + generated.keyId() + "." + generated.secret());
        assertThat(generated.hash())
                .hasSize(64)
                .isEqualTo(generator.hash(generated.secret()));
    }

    @Test
    void generateProducesUniqueKeys() {
        ApiKeyGenerator.GeneratedApiKey first = generator.generate();
        ApiKeyGenerator.GeneratedApiKey second = generator.generate();

        assertThat(first.keyId()).isNotEqualTo(second.keyId());
        assertThat(first.rawKey()).isNotEqualTo(second.rawKey());
        assertThat(first.hash()).isNotEqualTo(second.hash());
    }
}
