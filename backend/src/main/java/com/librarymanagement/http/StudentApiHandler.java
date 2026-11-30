package com.librarymanagement.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.dao.StudentDashboardDAO;
import com.librarymanagement.dao.StudentDashboardRepository;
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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class StudentApiHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(StudentApiHandler.class.getName());
    private static final String PREFIX = "/api/student";
    private static final int MAX_REQUEST_BYTES = 16 * 1024;
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^\\+?[0-9\\s().-]{7,30}$");

    private final SessionManager sessions;
    private final StudentDashboardRepository dashboard;
    private final ObjectMapper json = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);

    public StudentApiHandler(SessionManager sessions) {
        this(sessions, new StudentDashboardDAO());
    }

    StudentApiHandler(SessionManager sessions, StudentDashboardRepository dashboard) {
        this.sessions = sessions;
        this.dashboard = dashboard;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        HttpResponses.setSecurityHeaders(exchange);
        Optional<AuthenticatedUser> authenticated = sessions.getAuthenticatedUser(exchange);
        if (authenticated.isEmpty()) {
            send(exchange, 401, Map.of("message", "Sign in is required."));
            return;
        }
        AuthenticatedUser student = authenticated.get();
        if (student.role() != UserRole.STUDENT) {
            send(exchange, 403, Map.of("message", "Student access is required."));
            return;
        }

        String method = exchange.getRequestMethod();
        if (!"GET".equals(method) && !"PUT".equals(method)) {
            exchange.getResponseHeaders().set("Allow", "GET, PUT");
            send(exchange, 405, Map.of("message", "Method not allowed."));
            return;
        }
        if (!"GET".equals(method) && !isSameOrigin(exchange)) {
            send(exchange, 403, Map.of("message", "Request origin is not allowed."));
            return;
        }

        try {
            dispatch(exchange, student);
        } catch (AdminDashboardException exception) {
            send(exchange, exception.statusCode(), Map.of("message", exception.getMessage()));
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, Map.of("message", exception.getMessage()));
        } catch (SQLException exception) {
            if ("23505".equals(exception.getSQLState())) {
                send(exchange, 409, Map.of("message", "Another student already uses that email address."));
            } else {
                LOGGER.log(Level.SEVERE, "Student dashboard database operation failed.", exception);
                send(exchange, 500, Map.of("message", "The student dashboard could not complete this request."));
            }
        }
    }

    private void dispatch(HttpExchange exchange, AuthenticatedUser student) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(PREFIX + "/")) {
            send(exchange, 404, Map.of("message", "Student API route not found."));
            return;
        }
        String resource = path.substring(PREFIX.length() + 1);
        Map<String, String> query = queryParameters(exchange.getRequestURI());

        switch (resource) {
            case "dashboard" -> {
                if (!requireMethod(exchange, "GET")) {
                    return;
                }
                Map<String, Object> response = new HashMap<>(dashboard.summary(student.userId()));
                response.put("profile", dashboard.profile(student.userId()));
                send(exchange, 200, response);
            }
            case "books" -> {
                if (!requireMethod(exchange, "GET")) {
                    return;
                }
                String search = boundedQuery(query.getOrDefault("q", ""), "Search", 200);
                String category = boundedQuery(query.getOrDefault("category", ""), "Category", 100);
                send(exchange, 200, Map.of(
                        "books", dashboard.books(search, category),
                        "categories", dashboard.bookCategories()
                ));
            }
            case "issues" -> {
                if (!requireMethod(exchange, "GET")) {
                    return;
                }
                send(exchange, 200, Map.of("issues", dashboard.issues(student.userId())));
            }
            case "fines" -> {
                if (!requireMethod(exchange, "GET")) {
                    return;
                }
                send(exchange, 200, Map.of("fines", dashboard.fines(student.userId())));
            }
            case "notifications" -> {
                if (!requireMethod(exchange, "GET")) {
                    return;
                }
                send(exchange, 200, Map.of("notifications", dashboard.notifications(student.userId())));
            }
            case "profile" -> handleProfile(exchange, student.userId());
            default -> send(exchange, 404, Map.of("message", "Student API route not found."));
        }
    }

    private void handleProfile(HttpExchange exchange, long studentId) throws IOException, SQLException {
        if ("GET".equals(exchange.getRequestMethod())) {
            send(exchange, 200, dashboard.profile(studentId));
            return;
        }
        if (!requireMethod(exchange, "PUT")) {
            return;
        }
        JsonNode body = readJson(exchange);
        String fullName = requiredText(body, "fullName", 150);
        String email = requiredText(body, "email", 254).toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Enter a valid email address.");
        }
        String phoneNumber = requiredText(body, "phoneNumber", 30);
        if (!PHONE_PATTERN.matcher(phoneNumber).matches()
                || phoneNumber.chars().filter(Character::isDigit).count() < 7) {
            throw new IllegalArgumentException("Enter a valid phone number with at least 7 digits.");
        }
        dashboard.updateProfile(studentId, fullName, email, phoneNumber);
        send(exchange, 200, Map.of("message", "Profile updated successfully."));
    }

    private JsonNode readJson(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null
                || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
            throw new AdminDashboardException(415, "Send profile changes as application/json.");
        }
        byte[] body;
        try (var input = exchange.getRequestBody()) {
            body = input.readNBytes(MAX_REQUEST_BYTES + 1);
        }
        if (body.length > MAX_REQUEST_BYTES) {
            throw new AdminDashboardException(413, "Request body is too large.");
        }
        try {
            JsonNode parsed = json.readTree(body);
            if (parsed == null || !parsed.isObject()) {
                throw new IllegalArgumentException("Request body must be a JSON object.");
            }
            return parsed;
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Request body contains invalid JSON.");
        }
    }

    private static String requiredText(JsonNode body, String field, int maximumLength) {
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        String text = value.asText().strip();
        if (text.isEmpty() || text.length() > maximumLength) {
            throw new IllegalArgumentException(field + " is required and must be at most "
                    + maximumLength + " characters.");
        }
        return text;
    }

    private static String boundedQuery(String value, String label, int maximumLength) {
        if (value.length() > maximumLength) {
            throw new IllegalArgumentException(label + " must be at most " + maximumLength + " characters.");
        }
        return value.strip();
    }

    private static Map<String, String> queryParameters(URI uri) {
        Map<String, String> values = new HashMap<>();
        String query = uri.getRawQuery();
        if (query == null || query.isEmpty()) {
            return values;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(equals < 0 ? "" : pair.substring(equals + 1), StandardCharsets.UTF_8);
            values.putIfAbsent(key, value);
        }
        return values;
    }

    private boolean requireMethod(HttpExchange exchange, String allowed) throws IOException {
        if (!allowed.equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", allowed);
            send(exchange, 405, Map.of("message", "Method not allowed."));
            return false;
        }
        return true;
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

    private void send(HttpExchange exchange, int status, Object body) throws IOException {
        HttpResponses.sendJson(exchange, status, json.writeValueAsString(body));
    }
}
