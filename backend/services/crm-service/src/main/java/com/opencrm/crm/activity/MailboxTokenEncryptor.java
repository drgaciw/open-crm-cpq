package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Fail-closed AES-256-GCM encryptor for per-user mailbox OAuth tokens (DRG-521 / ADR-030 D-03 / DEC-034).
 *
 * <p>Generates a fresh 12-byte random IV per encryption and encodes {@code base64(iv || ciphertext || 16-byte tag)}.
 * Fails closed with HTTP {@code 503 MAILBOX_ENCRYPTION_UNCONFIGURED} whenever the configured base64 key is
 * missing, unparseable, or not exactly 32 bytes (256 bits).
 */
@Component
public class MailboxTokenEncryptor {

    private static final String ALGORITHM = "AES";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final MailboxCryptoProperties properties;
    private final SecureRandom secureRandom;

    public MailboxTokenEncryptor(MailboxCryptoProperties properties) {
        this.properties = properties;
        this.secureRandom = new SecureRandom();
    }

    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            throw new BusinessException("OAuth token must not be blank", HttpStatus.BAD_REQUEST, "INVALID_OAUTH_TOKEN");
        }
        SecretKey key = requireKey();
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[IV_BYTES + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, IV_BYTES);
            System.arraycopy(encrypted, 0, combined, IV_BYTES, encrypted.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("AES-256-GCM token encryption failed", ex);
        }
    }

    public String decrypt(String encodedCiphertext) {
        if (encodedCiphertext == null || encodedCiphertext.isBlank()) {
            throw new BusinessException("Encrypted OAuth token is absent", HttpStatus.CONFLICT, "MAILBOX_TOKEN_MISSING");
        }
        SecretKey key = requireKey();
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(encodedCiphertext.strip());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("Stored OAuth token payload is corrupt", HttpStatus.INTERNAL_SERVER_ERROR, "MAILBOX_TOKEN_CORRUPT");
        }
        if (combined.length <= IV_BYTES + (TAG_BITS / 8)) {
            throw new BusinessException("Stored OAuth token payload is truncated", HttpStatus.INTERNAL_SERVER_ERROR, "MAILBOX_TOKEN_CORRUPT");
        }
        byte[] iv = Arrays.copyOfRange(combined, 0, IV_BYTES);
        byte[] ciphertext = Arrays.copyOfRange(combined, IV_BYTES, combined.length);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new BusinessException(
                    "Unable to decrypt stored OAuth token with configured key",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAILBOX_TOKEN_DECRYPT_FAILED");
        }
    }

    private SecretKey requireKey() {
        String raw = properties.resolvedKeyBase64();
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(
                    "Mailbox token encryption key is not configured",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAILBOX_ENCRYPTION_UNCONFIGURED");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(raw);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(
                    "Mailbox token encryption key is not valid base64",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAILBOX_ENCRYPTION_UNCONFIGURED");
        }
        if (decoded.length != KEY_BYTES) {
            throw new BusinessException(
                    "Mailbox token encryption key must decode to exactly 32 bytes (AES-256)",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MAILBOX_ENCRYPTION_UNCONFIGURED");
        }
        return new SecretKeySpec(decoded, ALGORITHM);
    }
}
