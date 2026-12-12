package com.opencrm.crm.activity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for mailbox OAuth token encryption (DRG-521 / DEC-034).
 *
 * <p>No default or fallback key is ever shipped in source code: the 32-byte base64 AES-256 key must be
 * injected via configuration or environment ({@code opencrm.crm.mailbox.token-encryption-key-base64} or
 * {@code opencrm.crm.mailbox.token-encryption-key}), failing closed when absent or invalid.
 */
@Component
@ConfigurationProperties(prefix = "opencrm.crm.mailbox")
public class MailboxCryptoProperties {

    private String tokenEncryptionKeyBase64;
    private String tokenEncryptionKey;

    public String getTokenEncryptionKeyBase64() {
        return tokenEncryptionKeyBase64;
    }

    public void setTokenEncryptionKeyBase64(String tokenEncryptionKeyBase64) {
        this.tokenEncryptionKeyBase64 = tokenEncryptionKeyBase64;
    }

    public String getTokenEncryptionKey() {
        return tokenEncryptionKey;
    }

    public void setTokenEncryptionKey(String tokenEncryptionKey) {
        this.tokenEncryptionKey = tokenEncryptionKey;
    }

    String resolvedKeyBase64() {
        if (tokenEncryptionKeyBase64 != null && !tokenEncryptionKeyBase64.isBlank()) {
            return tokenEncryptionKeyBase64.strip();
        }
        if (tokenEncryptionKey != null && !tokenEncryptionKey.isBlank()) {
            return tokenEncryptionKey.strip();
        }
        return null;
    }
}
