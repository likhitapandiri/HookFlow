package com.hookflow.security;

import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

@Component
public class ApiKeyGenerator {

    private final SecureRandom secureRandom = new SecureRandom();

    public GeneratedApiKey generate() {
        byte[] keyIdBytes = new byte[9];
        byte[] secretBytes = new byte[32];

        secureRandom.nextBytes(keyIdBytes);
        secureRandom.nextBytes(secretBytes);

        String keyId = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(keyIdBytes);

        String secret = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(secretBytes);

        String rawKey = "hf_live_" + keyId + "." + secret;

        return new GeneratedApiKey(
                keyId,
                secret,
                rawKey,
                hash(secret)
        );
    }

    public String hash(String secret) {
        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record GeneratedApiKey(
            String keyId,
            String secret,
            String rawKey,
            String hash
    ) {}
}
