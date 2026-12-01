package com.librarymanagement.email;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.MessagingException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResendEmailServiceTest {
    private static final String API_KEY = "test-resend-key-do-not-log";
    private static final ObjectMapper JSON = new ObjectMapper();

    private HttpServer server;
    private URI endpoint;
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    private final AtomicInteger responseDelayMillis = new AtomicInteger();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> contentType = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @BeforeEach
    void startLocalResendStub() throws IOException {
        responseStatus.set(200);
        responseDelayMillis.set(0);
        authorization.set(null);
        contentType.set(null);
        requestBody.set(null);

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int delay = responseDelayMillis.get();
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] response = "{\"error\":\"private provider detail\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseStatus.get(), response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/emails");
    }

    @AfterEach
    void stopLocalResendStub() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsSerializedEmailToResendUsingExpectedHeaders() throws Exception {
        service(API_KEY, Duration.ofSeconds(2)).send(
                "student@example.test",
                "Due date reminder",
                "Please return your book.",
                "<p>Please return your book.</p>"
        );

        assertEquals("Bearer " + API_KEY, authorization.get());
        assertEquals("application/json", contentType.get());
        JsonNode payload = JSON.readTree(requestBody.get());
        assertEquals("library@example.test", payload.path("from").asText());
        assertEquals("student@example.test", payload.path("to").get(0).asText());
        assertEquals("Due date reminder", payload.path("subject").asText());
        assertEquals("Please return your book.", payload.path("text").asText());
        assertEquals("<p>Please return your book.</p>", payload.path("html").asText());
    }

    @Test
    void rejectsInvalidRecipientsBeforeMakingARequest() {
        MessagingException error = assertThrows(
                MessagingException.class,
                () -> service(API_KEY, Duration.ofSeconds(2))
                        .send("not-an-email", "Subject", "Plain text", "<p>HTML</p>")
        );

        assertTrue(error.getMessage().contains("Recipient"));
        assertNull(requestBody.get());
    }

    @Test
    void reportsMissingApiKeyWithoutMakingARequest() {
        MessagingException error = assertThrows(
                MessagingException.class,
                () -> service(null, Duration.ofSeconds(2))
                        .send("student@example.test", "Subject", "Plain text", "<p>HTML</p>")
        );

        assertTrue(error.getMessage().contains("RESEND_API_KEY"));
        assertNull(requestBody.get());
    }

    @Test
    void rejectsMissingSubjectOrMessageBodies() {
        ResendEmailService service = service(API_KEY, Duration.ofSeconds(2));

        assertThrows(MessagingException.class, () -> service.send(
                "student@example.test", " \n ", "Plain text", "<p>HTML</p>"
        ));
        assertThrows(MessagingException.class, () -> service.send(
                "student@example.test", "Subject", "", "<p>HTML</p>"
        ));
        assertNull(requestBody.get());
    }

    @Test
    void convertsResendFailureResponseWithoutExposingItsBody() {
        responseStatus.set(422);

        MessagingException error = assertThrows(
                MessagingException.class,
                () -> service(API_KEY, Duration.ofSeconds(2)).send(
                        "student@example.test", "Subject", "Plain text", "<p>HTML</p>"
                )
        );

        assertTrue(error.getMessage().contains("422"));
        assertFalse(error.getMessage().contains("private provider detail"));
        assertFalse(error.toString().contains(API_KEY));
    }

    @Test
    void convertsRequestTimeoutToMessagingException() {
        responseDelayMillis.set(500);

        MessagingException error = assertThrows(
                MessagingException.class,
                () -> service(API_KEY, Duration.ofMillis(50)).send(
                        "student@example.test", "Subject", "Plain text", "<p>HTML</p>"
                )
        );

        assertTrue(error.getMessage().contains("network or timeout"));
        assertFalse(error.toString().contains(API_KEY));
    }

    @Test
    void convertsNetworkFailureToMessagingException() {
        server.stop(0);
        server = null;

        MessagingException error = assertThrows(
                MessagingException.class,
                () -> service(API_KEY, Duration.ofSeconds(2)).send(
                        "student@example.test", "Subject", "Plain text", "<p>HTML</p>"
                )
        );

        assertTrue(error.getMessage().contains("network or timeout"));
        assertFalse(error.toString().contains(API_KEY));
    }

    @Test
    void defaultsTheSenderToResendTestAddressWhenNoSenderIsConfigured() throws Exception {
        ResendEmailService service = new ResendEmailService(
                HttpClient.newHttpClient(),
                Map.of("RESEND_API_KEY", API_KEY),
                endpoint,
                Duration.ofSeconds(2)
        );

        service.send("student@example.test", "Subject", "Plain text", "<p>HTML</p>");

        assertEquals("onboarding@resend.dev", JSON.readTree(requestBody.get()).path("from").asText());
    }

    private ResendEmailService service(String apiKey, Duration timeout) {
        return new ResendEmailService(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build(),
                apiKey,
                "library@example.test",
                endpoint,
                timeout
        );
    }
}
