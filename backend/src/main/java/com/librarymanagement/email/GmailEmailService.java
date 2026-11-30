package com.librarymanagement.email;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Properties;

public final class GmailEmailService implements EmailSender {
    private final GmailSmtpConfig config;
    private final Session session;

    public GmailEmailService(GmailSmtpConfig config) {
        this.config = Objects.requireNonNull(config);
        Properties properties = new Properties();
        properties.setProperty("mail.smtp.host", config.host());
        properties.setProperty("mail.smtp.port", Integer.toString(config.port()));
        properties.setProperty("mail.smtp.auth", Boolean.toString(config.authenticationEnabled()));
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(config.startTlsEnabled()));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(config.startTlsEnabled()));
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.connectiontimeout", "10000");
        properties.setProperty("mail.smtp.timeout", "10000");
        properties.setProperty("mail.smtp.writetimeout", "10000");
        session = Session.getInstance(properties, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(config.username(), config.appPassword());
            }
        });
        session.setDebug(false);
    }

    @Override
    public void send(String recipient, String subject, String plainTextBody, String htmlBody)
            throws MessagingException {
        if (subject == null || subject.isBlank() || subject.contains("\r") || subject.contains("\n")) {
            throw new MessagingException("Email subject is empty or contains invalid line breaks.");
        }
        if (plainTextBody == null || htmlBody == null) {
            throw new MessagingException("Both plain-text and HTML email bodies are required.");
        }

        InternetAddress[] recipients = InternetAddress.parse(recipient, true);
        if (recipients.length != 1 || recipients[0].getAddress() == null) {
            throw new MessagingException("Exactly one valid recipient email address is required.");
        }

        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(config.username(), true));
        message.setRecipients(Message.RecipientType.TO, recipients);
        message.setSubject(subject, StandardCharsets.UTF_8.name());

        MimeBodyPart plainTextPart = new MimeBodyPart();
        plainTextPart.setText(plainTextBody, StandardCharsets.UTF_8.name());
        MimeBodyPart htmlPart = new MimeBodyPart();
        htmlPart.setContent(htmlBody, "text/html; charset=UTF-8");
        MimeMultipart alternative = new MimeMultipart("alternative");
        alternative.addBodyPart(plainTextPart);
        alternative.addBodyPart(htmlPart);
        message.setContent(alternative);

        Transport.send(message);
    }
}
