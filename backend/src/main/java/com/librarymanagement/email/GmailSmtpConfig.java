package com.librarymanagement.email;

import java.util.Map;
import java.util.Objects;

public final class GmailSmtpConfig {
    private final String host;
    private final int port;
    private final String username;
    private final String appPassword;
    private final boolean authenticationEnabled;
    private final boolean startTlsEnabled;

    private GmailSmtpConfig(
            String host,
            int port,
            String username,
            String appPassword,
            boolean authenticationEnabled,
            boolean startTlsEnabled
    ) {
        this.host = host;
        this.port = port;
        this.username = username;
        this.appPassword = appPassword;
        this.authenticationEnabled = authenticationEnabled;
        this.startTlsEnabled = startTlsEnabled;
    }

    public static GmailSmtpConfig fromEnvironment() {
        return fromEnvironment(System.getenv());
    }

    static GmailSmtpConfig fromEnvironment(Map<String, String> environment) {
        Objects.requireNonNull(environment);
        String host = required(environment, "GMAIL_SMTP_HOST");
        String portValue = required(environment, "GMAIL_SMTP_PORT");
        int port;
        try {
            port = Integer.parseInt(portValue);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("GMAIL_SMTP_PORT must be a valid TCP port.", exception);
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("GMAIL_SMTP_PORT must be between 1 and 65535.");
        }

        String username = required(environment, "GMAIL_SMTP_USERNAME");
        String appPassword = required(environment, "GMAIL_SMTP_APP_PASSWORD").replaceAll("\\s", "");
        boolean authenticationEnabled = requiredTrue(environment, "GMAIL_SMTP_AUTH");
        boolean startTlsEnabled = requiredTrue(environment, "GMAIL_SMTP_STARTTLS_ENABLE");

        return new GmailSmtpConfig(
                host,
                port,
                username,
                appPassword,
                authenticationEnabled,
                startTlsEnabled
        );
    }

    String host() {
        return host;
    }

    int port() {
        return port;
    }

    String username() {
        return username;
    }

    String appPassword() {
        return appPassword;
    }

    boolean authenticationEnabled() {
        return authenticationEnabled;
    }

    boolean startTlsEnabled() {
        return startTlsEnabled;
    }

    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Required environment variable " + name + " is not set.");
        }
        return value.trim();
    }

    private static boolean requiredTrue(Map<String, String> environment, String name) {
        if (!"true".equalsIgnoreCase(required(environment, name))) {
            throw new IllegalArgumentException(name + " must be true for secure Gmail SMTP delivery.");
        }
        return true;
    }
}
