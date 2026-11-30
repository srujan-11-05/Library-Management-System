package com.librarymanagement.http;

import com.librarymanagement.auth.AuthenticationService;
import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AuthHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(AuthHandler.class.getName());
    private static final int MAX_REQUEST_BYTES = 8192;
    private static final String INVALID_CREDENTIALS =
            "{\"message\":\"Invalid credentials or inactive account.\"}";

    private final AuthenticationService authenticationService;
    private final SessionManager sessionManager;

    public AuthHandler(AuthenticationService authenticationService, SessionManager sessionManager) {
        this.authenticationService = authenticationService;
        this.sessionManager = sessionManager;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        HttpResponses.setSecurityHeaders(exchange);
        String path = exchange.getRequestURI().getPath();

        if ("GET".equals(exchange.getRequestMethod()) && "/api/auth/session".equals(path)) {
            sendCurrentSession(exchange);
            return;
        }

        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET, POST");
            HttpResponses.sendJson(exchange, 405, "{\"message\":\"Method not allowed.\"}");
            return;
        }

        if (!isSameOrigin(exchange)) {
            HttpResponses.sendJson(exchange, 403, "{\"message\":\"Request origin is not allowed.\"}");
            return;
        }

        if ("/api/auth/logout".equals(path)) {
            sessionManager.invalidateSession(exchange);
            HttpResponses.sendNoContent(exchange);
            return;
        }

        UserRole role = switch (path) {
            case "/api/auth/admin/login" -> UserRole.ADMIN;
            case "/api/auth/student/login" -> UserRole.STUDENT;
            default -> null;
        };
        if (role == null) {
            HttpResponses.sendJson(exchange, 404, "{\"message\":\"Authentication route not found.\"}");
            return;
        }

        handleLogin(exchange, role);
    }

    private void handleLogin(HttpExchange exchange, UserRole role) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null
                || !contentType.toLowerCase(java.util.Locale.ROOT).startsWith(
                        "application/x-www-form-urlencoded")) {
            HttpResponses.sendJson(exchange, 415, "{\"message\":\"Expected form-encoded login details.\"}");
            return;
        }

        Map<String, String> form;
        try {
            form = readForm(exchange);
        } catch (IllegalArgumentException exception) {
            HttpResponses.sendJson(exchange, 400, "{\"message\":\"Invalid login form data.\"}");
            return;
        }

        String identifier = form.get("identifier");
        String passwordValue = form.get("password");
        if (identifier == null || passwordValue == null
                || identifier.isBlank() || identifier.length() > 254
                || passwordValue.isEmpty() || passwordValue.length() > 1024) {
            HttpResponses.sendJson(exchange, 400, "{\"message\":\"Enter your account ID and password.\"}");
            return;
        }

        char[] password = passwordValue.toCharArray();
        try {
            Optional<AuthenticatedUser> user = authenticationService.authenticate(role, identifier, password);
            if (user.isEmpty()) {
                HttpResponses.sendJson(exchange, 401, INVALID_CREDENTIALS);
                return;
            }

            String sessionId = sessionManager.createSession(user.get());
            sessionManager.addSessionCookie(exchange, sessionId);
            HttpResponses.sendJson(
                    exchange,
                    200,
                    "{\"redirectUrl\":" + HttpResponses.jsonString(role.dashboardPath()) + "}"
            );
        } catch (SQLException exception) {
            LOGGER.log(Level.SEVERE, "Database error while authenticating a " + role.name().toLowerCase() + ".", exception);
            HttpResponses.sendJson(
                    exchange,
                    503,
                    "{\"message\":\"Sign-in is temporarily unavailable. Please try again.\"}"
            );
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    private void sendCurrentSession(HttpExchange exchange) throws IOException {
        Optional<AuthenticatedUser> user = sessionManager.getAuthenticatedUser(exchange);
        if (user.isEmpty()) {
            HttpResponses.sendJson(exchange, 401, "{\"message\":\"Sign in is required.\"}");
            return;
        }

        AuthenticatedUser authenticatedUser = user.get();
        String json = "{\"userId\":" + authenticatedUser.userId()
                + ",\"role\":" + HttpResponses.jsonString(authenticatedUser.role().name().toLowerCase())
                + ",\"displayName\":" + HttpResponses.jsonString(authenticatedUser.fullName()) + "}";
        HttpResponses.sendJson(exchange, 200, json);
    }

    private Map<String, String> readForm(HttpExchange exchange) throws IOException {
        byte[] body;
        try (var input = exchange.getRequestBody()) {
            body = input.readNBytes(MAX_REQUEST_BYTES + 1);
        }
        if (body.length > MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("Form body is too large.");
        }

        String encodedForm = new String(body, StandardCharsets.UTF_8);
        Map<String, String> values = new HashMap<>();
        if (encodedForm.isEmpty()) {
            return values;
        }

        for (String pair : encodedForm.split("&")) {
            int separator = pair.indexOf('=');
            if (separator <= 0) {
                throw new IllegalArgumentException("Malformed form field.");
            }

            String key = URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8);
            if (!"identifier".equals(key) && !"password".equals(key)) {
                throw new IllegalArgumentException("Unexpected form field.");
            }
            if (values.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Duplicate form field.");
            }
        }
        return values;
    }

    private boolean isSameOrigin(HttpExchange exchange) {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin == null) {
            return true;
        }

        try {
            URI originUri = URI.create(origin);
            String requestHost = exchange.getRequestHeaders().getFirst("Host");
            return requestHost != null
                    && originUri.getHost() != null
                    && originUri.getRawAuthority() != null
                    && originUri.getRawAuthority().equalsIgnoreCase(requestHost)
                    && originUri.getUserInfo() == null
                    && originUri.getQuery() == null
                    && originUri.getFragment() == null
                    && ("http".equals(originUri.getScheme()) || "https".equals(originUri.getScheme()));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
