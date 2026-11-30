package com.librarymanagement.email;

import jakarta.mail.MessagingException;

public final class GmailSmtpTestUtility {
    private static final String SUBJECT = "Library Management System - SMTP Test";
    private static final String BODY = "Gmail SMTP integration is working successfully.";

    private GmailSmtpTestUtility() {
    }

    public static void main(String[] args) {
        if (args.length != 1 || args[0].isBlank()) {
            System.err.println("Usage: GmailSmtpTestUtility <recipient-email>");
            System.exit(2);
            return;
        }

        try {
            GmailSmtpConfig config = GmailSmtpConfig.fromEnvironment();
            sendTestEmail(args[0], new GmailEmailService(config));
            System.out.println("SMTP test email sent successfully.");
        } catch (MessagingException | IllegalArgumentException exception) {
            String detail = exception instanceof IllegalArgumentException
                    ? exception.getMessage()
                    : exception.getClass().getSimpleName() + ". Check the recipient and Gmail SMTP settings.";
            System.err.println("SMTP test email failed: " + detail);
            System.exit(1);
        }
    }

    static void sendTestEmail(String recipient, EmailSender emailSender) throws MessagingException {
        emailSender.send(
                recipient,
                SUBJECT,
                BODY,
                "<!doctype html><html><body><p>" + BODY + "</p></body></html>"
        );
    }
}
