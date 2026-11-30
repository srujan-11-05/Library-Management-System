package com.librarymanagement.email;

import jakarta.mail.MessagingException;

@FunctionalInterface
public interface EmailSender {
    void send(String recipient, String subject, String plainTextBody, String htmlBody)
            throws MessagingException;
}
