package com.opencrm.crm.activity;

import com.opencrm.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.security.SecureRandom;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("unit")
@DisplayName("DRG-521 MailboxTokenEncryptor AES-256-GCM unit tests")
class MailboxTokenEncryptorTest {

    private static String randomKeyBase64(int bytes) {
        byte[] raw = new byte[bytes];
        new SecureRandom().nextBytes(raw);
        return Base64.getEncoder().encodeToString(raw);
    }

    @Test
    void encryptDecryptRoundTripUsesRandomIvAndHidesPlaintext() {
        MailboxCryptoProperties props = new MailboxCryptoProperties();
        props.setTokenEncryptionKeyBase64(randomKeyBase64(32));
        MailboxTokenEncryptor encryptor = new MailboxTokenEncryptor(props);

        String secret = "ya29.a0AfB_byC-oauth-access-token";
        String c1 = encryptor.encrypt(secret);
        String c2 = encryptor.encrypt(secret);

        assertThat(c1).isNotEqualTo(c2);
        assertThat(c1).doesNotContain(secret);
        assertThat(c2).doesNotContain(secret);
        assertThat(encryptor.decrypt(c1)).isEqualTo(secret);
        assertThat(encryptor.decrypt(c2)).isEqualTo(secret);
    }

    @Test
    void supportsAlternateTokenEncryptionKeyPropertyName() {
        MailboxCryptoProperties props = new MailboxCryptoProperties();
        props.setTokenEncryptionKey(randomKeyBase64(32));
        MailboxTokenEncryptor encryptor = new MailboxTokenEncryptor(props);

        String encrypted = encryptor.encrypt("refresh-token-value");
        assertThat(encryptor.decrypt(encrypted)).isEqualTo("refresh-token-value");
    }

    @Test
    void failsClosedWhenKeyIsMissingOrWrongLength() {
        MailboxTokenEncryptor unconfigured = new MailboxTokenEncryptor(new MailboxCryptoProperties());
        assertThatThrownBy(() -> unconfigured.encrypt("token"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(be.getErrorCode()).isEqualTo("MAILBOX_ENCRYPTION_UNCONFIGURED");
                });

        MailboxCryptoProperties shortKey = new MailboxCryptoProperties();
        shortKey.setTokenEncryptionKeyBase64(randomKeyBase64(16));
        MailboxTokenEncryptor shortEncryptor = new MailboxTokenEncryptor(shortKey);
        assertThatThrownBy(() -> shortEncryptor.encrypt("token"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MAILBOX_ENCRYPTION_UNCONFIGURED");

        MailboxCryptoProperties badBase64 = new MailboxCryptoProperties();
        badBase64.setTokenEncryptionKeyBase64("not!!valid!!base64");
        MailboxTokenEncryptor badEncryptor = new MailboxTokenEncryptor(badBase64);
        assertThatThrownBy(() -> badEncryptor.encrypt("token"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MAILBOX_ENCRYPTION_UNCONFIGURED");
    }

    @Test
    void tamperedCiphertextFailsGcmAuthentication() {
        MailboxCryptoProperties props = new MailboxCryptoProperties();
        props.setTokenEncryptionKeyBase64(randomKeyBase64(32));
        MailboxTokenEncryptor encryptor = new MailboxTokenEncryptor(props);

        String encoded = encryptor.encrypt("sensitive-refresh-token");
        byte[] bytes = Base64.getDecoder().decode(encoded);
        bytes[bytes.length - 1] ^= 0x01;
        String tampered = Base64.getEncoder().encodeToString(bytes);

        assertThatThrownBy(() -> encryptor.decrypt(tampered))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo("MAILBOX_TOKEN_DECRYPT_FAILED");
    }
}
