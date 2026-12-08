package com.hookflow.security;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretEncryptionServiceTest {

    private static final String VALID_BASE64_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    @Test
    void encryptAndDecryptRoundTripsPlaintextWithUniqueNonces() {
        SecretEncryptionService service = new SecretEncryptionService(VALID_BASE64_KEY);
        String plaintext = "whsec_test_signing_secret_123";

        String encryptedA = service.encrypt(plaintext);
        String encryptedB = service.encrypt(plaintext);

        assertThat(encryptedA).isNotEqualTo(plaintext);
        assertThat(encryptedA).isNotEqualTo(encryptedB);
        assertThat(service.decrypt(encryptedA)).isEqualTo(plaintext);
        assertThat(service.decrypt(encryptedB)).isEqualTo(plaintext);
    }

    @Test
    void constructorRejectsInvalidKeyLength() {
        String shortKey = Base64.getEncoder().encodeToString("short".getBytes());

        assertThatThrownBy(() -> new SecretEncryptionService(shortKey))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void decryptRejectsTamperedCiphertext() {
        SecretEncryptionService service = new SecretEncryptionService(VALID_BASE64_KEY);
        String encrypted = service.encrypt("whsec_secret");
        byte[] bytes = Base64.getDecoder().decode(encrypted);
        bytes[bytes.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(bytes);

        assertThatThrownBy(() -> service.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class);
    }
}
