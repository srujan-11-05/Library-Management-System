package com.librarymanagement.email;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.mail.MessagingException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public final class ResendEmailService implements EmailSender {

    private static final URI RESEND_ENDPOINT =
            URI.create("https://api.resend.com/emails");

    private static final Duration CONNECT_TIMEOUT =
            Duration.ofSeconds(5);

    private static final Duration REQUEST_TIMEOUT =
            Duration.ofSeconds(15);

    private static final String DEFAULT_FROM_EMAIL =
            "onboarding@resend.dev";

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+$");

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient httpClient;
    private final String apiKey;
    private final String fromEmail;
    private final URI endpoint;
    private final Duration requestTimeout;

    public ResendEmailService() {
        this(
                HttpClient.newBuilder()
                        .connectTimeout(CONNECT_TIMEOUT)
                        .build(),
                System.getenv(),
                RESEND_ENDPOINT,
                REQUEST_TIMEOUT
        );
    }

    ResendEmailService(
            HttpClient httpClient,
            Map<String, String> environment,
            URI endpoint,
            Duration requestTimeout
    ) {
        this(
                httpClient,
                environment.get("RESEND_API_KEY"),
                environment.getOrDefault(
                        "RESEND_FROM_EMAIL",
                        DEFAULT_FROM_EMAIL
                ),
                endpoint,
                requestTimeout
        );
    }

    ResendEmailService(
            HttpClient httpClient,
            String apiKey,
            String fromEmail,
            URI endpoint,
            Duration requestTimeout
    ) {
        this.httpClient = Objects.requireNonNull(httpClient);
        this.apiKey = apiKey;
        this.fromEmail = fromEmail;
        this.endpoint = Objects.requireNonNull(endpoint);
        this.requestTimeout = Objects.requireNonNull(requestTimeout);
    }

    @Override
    public void send(
            String recipient,
            String subject,
            String plainTextBody,
            String htmlBody
    ) throws MessagingException {

        // Validate API key
        if (apiKey == null || apiKey.isBlank()) {
            throw new MessagingException(
                    "RESEND_API_KEY environment variable is missing."
            );
        }

        // Validate sender
        validateEmail(fromEmail, "Sender");

        // Validate recipient
        validateEmail(recipient, "Recipient");

        // Validate subject
        if (subject == null || subject.isBlank()
                || subject.contains("\r")
                || subject.contains("\n")) {

            throw new MessagingException(
                    "Email subject is invalid."
            );
        }

        // Validate email body
        if (plainTextBody == null || plainTextBody.isBlank()
                || htmlBody == null || htmlBody.isBlank()) {

            throw new MessagingException(
                    "Email body cannot be empty."
            );
        }

        // Create JSON payload
        ObjectNode payload = JSON.createObjectNode();

        payload.put("from", fromEmail);

        payload.set(
                "to",
                JSON.valueToTree(List.of(recipient))
        );

        payload.put("subject", subject);
        payload.put("text", plainTextBody);
        payload.put("html", htmlBody);

        try {

            // Build HTTP request
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(requestTimeout)
                    .header(
                            "Authorization",
                            "Bearer " + apiKey
                    )
                    .header(
                            "Content-Type",
                            "application/json"
                    )
                    .POST(
                            HttpRequest.BodyPublishers.ofByteArray(
                                    JSON.writeValueAsBytes(payload)
                            )
                    )
                    .build();

            // Send request and capture response body
            HttpResponse<String> response =
                    httpClient.send(
                            request,
                            HttpResponse.BodyHandlers.ofString()
                    );

            // Check response status
            if (response.statusCode() < 200
                    || response.statusCode() >= 300) {

                throw new MessagingException(
                        "Resend API failed. HTTP Status: "
                                + response.statusCode()
                                + ". Response: "
                                + response.body()
                );
            }

            System.out.println(
                    "Email successfully accepted by Resend for: "
                            + recipient
            );

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new MessagingException(
                    "Resend request was interrupted.",
                    exception
            );

        } catch (IOException exception) {

            throw new MessagingException(
                    "Resend network or timeout error: "
                            + exception.getMessage(),
                    exception
            );
        }
    }

    private static void validateEmail(
            String email,
            String label
    ) throws MessagingException {

        if (email == null
                || email.length() > 254
                || !EMAIL_PATTERN.matcher(email).matches()) {

            throw new MessagingException(
                    label + " email address is invalid."
            );
        }
    }
}
