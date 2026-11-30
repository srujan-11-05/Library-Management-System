package com.librarymanagement.email;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GmailSmtpConfigTest {
    private static final String APP_PASSWORD = "test-only-marker";

    @Test
    void readsGmailSettingsAndKeepsCredentialsOutOfItsStringRepresentation() {
        GmailSmtpConfig config = GmailSmtpConfig.fromEnvironment(Map.of(
                "GMAIL_SMTP_HOST", "smtp.gmail.com",
                "GMAIL_SMTP_PORT", "587",
                "GMAIL_SMTP_USERNAME", "library@example.test",
                "GMAIL_SMTP_APP_PASSWORD", APP_PASSWORD,
                "GMAIL_SMTP_AUTH", "true",
                "GMAIL_SMTP_STARTTLS_ENABLE", "true"
        ));

        assertEquals("smtp.gmail.com", config.host());
        assertEquals(587, config.port());
        assertEquals("library@example.test", config.username());
        assertTrue(config.authenticationEnabled());
        assertTrue(config.startTlsEnabled());
        assertFalse(config.toString().contains(APP_PASSWORD));
    }

    @Test
    void rejectsConfigurationWithoutStartTls() {
        Map<String, String> environment = Map.of(
                "GMAIL_SMTP_HOST", "smtp.gmail.com",
                "GMAIL_SMTP_PORT", "587",
                "GMAIL_SMTP_USERNAME", "library@example.test",
                "GMAIL_SMTP_APP_PASSWORD", APP_PASSWORD,
                "GMAIL_SMTP_AUTH", "true",
                "GMAIL_SMTP_STARTTLS_ENABLE", "false"
        );

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> GmailSmtpConfig.fromEnvironment(environment)
        );
        assertTrue(!exception.getMessage().contains(APP_PASSWORD));
    }
}
