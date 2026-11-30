package com.librarymanagement.email;

import jakarta.mail.MessagingException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GmailSmtpTestUtilityTest {
    @Test
    void delegatesOneTestEmailToMockedSenderWithoutConnectingToSmtp() throws MessagingException {
        AtomicInteger sendCount = new AtomicInteger();

        GmailSmtpTestUtility.sendTestEmail(
                "recipient@example.test",
                (recipient, subject, plainTextBody, htmlBody) -> {
                    sendCount.incrementAndGet();
                    assertEquals("recipient@example.test", recipient);
                    assertEquals("Library Management System - SMTP Test", subject);
                    assertEquals("Gmail SMTP integration is working successfully.", plainTextBody);
                    assertEquals(
                            "<!doctype html><html><body><p>Gmail SMTP integration is working successfully.</p></body></html>",
                            htmlBody
                    );
                }
        );

        assertEquals(1, sendCount.get());
    }
}
