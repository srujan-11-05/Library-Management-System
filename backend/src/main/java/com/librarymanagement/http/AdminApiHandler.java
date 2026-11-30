package com.librarymanagement.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.librarymanagement.auth.PasswordUtil;
import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.dao.AdminDashboardDAO;
import com.librarymanagement.dao.FineRateSettingsRepository;
import com.librarymanagement.email.EmailDeliverySettings;
import com.librarymanagement.email.NotificationDeliveryRepository.SingleDeliveryResult;
import com.librarymanagement.email.NotificationDeliveryRepository.SingleDeliveryStatus;
import com.librarymanagement.email.NotificationDeliveryService;
import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

public final class AdminApiHandler implements HttpHandler {
    private static final Logger LOGGER = Logger.getLogger(AdminApiHandler.class.getName());
    private static final String PREFIX = "/api/admin";
    private static final int MAX_REQUEST_BYTES = 64 * 1024;
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Set<String> STUDENT_STATUSES = Set.of("active", "inactive", "suspended");
    private static final Set<String> NOTIFICATION_TYPES =
            Set.of("due_reminder", "overdue", "fine_notice", "general");
    private static final Set<String> PAYMENT_METHODS =
            Set.of("cash", "bank_transfer", "card", "other");

    private final SessionManager sessions;
    private final AdminDashboardDAO dashboard;
    private final NotificationDeliveryService notificationDelivery;
    private final StudentPasswordReset studentPasswordReset;
    private final FineRateSettingsRepository fineRateSettings;
    private final ObjectMapper json = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true)
            .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);

    public AdminApiHandler(SessionManager sessions) {
        this(sessions, new AdminDashboardDAO(), new NotificationDeliveryService());
    }

    AdminApiHandler(SessionManager sessions, AdminDashboardDAO dashboard) {
        this(sessions, dashboard, new NotificationDeliveryService());
    }

    AdminApiHandler(
            SessionManager sessions,
            AdminDashboardDAO dashboard,
            NotificationDeliveryService notificationDelivery
    ) {
        this(sessions, dashboard, notificationDelivery, dashboard::resetStudentPassword);
    }

    AdminApiHandler(
            SessionManager sessions,
            AdminDashboardDAO dashboard,
            NotificationDeliveryService notificationDelivery,
            StudentPasswordReset studentPasswordReset
    ) {
        this(sessions, dashboard, notificationDelivery, studentPasswordReset, dashboard);
    }

    AdminApiHandler(
            SessionManager sessions,
            AdminDashboardDAO dashboard,
            NotificationDeliveryService notificationDelivery,
            StudentPasswordReset studentPasswordReset,
            FineRateSettingsRepository fineRateSettings
    ) {
        this.sessions = sessions;
        this.dashboard = dashboard;
        this.notificationDelivery = notificationDelivery;
        this.studentPasswordReset = studentPasswordReset;
        this.fineRateSettings = fineRateSettings;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        HttpResponses.setSecurityHeaders(exchange);
        Optional<AuthenticatedUser> authenticated = sessions.getAuthenticatedUser(exchange);
        if (authenticated.isEmpty()) {
            send(exchange, 401, Map.of("message", "Sign in is required."));
            return;
        }
        AuthenticatedUser admin = authenticated.get();
        if (admin.role() != UserRole.ADMIN) {
            send(exchange, 403, Map.of("message", "Administrator access is required."));
            return;
        }

        String method = exchange.getRequestMethod();
        if (!Set.of("GET", "POST", "PUT", "DELETE").contains(method)) {
            exchange.getResponseHeaders().set("Allow", "GET, POST, PUT, DELETE");
            send(exchange, 405, Map.of("message", "Method not allowed."));
            return;
        }
        if (!"GET".equals(method) && !isSameOrigin(exchange)) {
            send(exchange, 403, Map.of("message", "Request origin is not allowed."));
            return;
        }

        try {
            dispatch(exchange, admin);
        } catch (AdminDashboardException exception) {
            send(exchange, exception.statusCode(), Map.of("message", exception.getMessage()));
        } catch (IllegalArgumentException exception) {
            send(exchange, 400, Map.of("message", exception.getMessage()));
        } catch (SQLException exception) {
            LOGGER.log(Level.SEVERE, "Admin dashboard database operation failed.", exception);
            send(exchange, sqlStatus(exception), Map.of("message", sqlMessage(exception)));
        }
    }

    private void dispatch(HttpExchange exchange, AuthenticatedUser admin) throws IOException, SQLException {
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(PREFIX + "/")) {
            send(exchange, 404, Map.of("message", "Admin API route not found."));
            return;
        }
        String[] parts = path.substring(PREFIX.length() + 1).split("/");
        String method = exchange.getRequestMethod();
        Map<String, String> query = queryParameters(exchange.getRequestURI());

        if (parts.length == 1 && "overview".equals(parts[0]) && "GET".equals(method)) {
            send(exchange, 200, dashboard.overview());
        } else if (parts.length == 1 && "books".equals(parts[0])) {
            handleBooks(exchange, query, method);
        } else if (parts.length == 2 && "books".equals(parts[0])) {
            handleBook(exchange, parts[1], query, method);
        } else if (parts.length == 3 && "books".equals(parts[0]) && "restore".equals(parts[2])
                && "POST".equals(method)) {
            dashboard.setBookArchived(id(parts[1]), false);
            send(exchange, 200, Map.of("message", "Book restored to the active catalogue."));
        } else if (parts.length == 1 && "students".equals(parts[0])) {
            handleStudents(exchange, query, method);
        } else if (parts.length == 2 && "students".equals(parts[0]) && "PUT".equals(method)) {
            handleStudent(exchange, id(parts[1]));
        } else if (parts.length == 3 && "students".equals(parts[0])
                && "reset-password".equals(parts[2]) && "POST".equals(method)) {
            handleStudentPasswordReset(exchange, id(parts[1]));
        } else if (parts.length == 1 && "issues".equals(parts[0])) {
            handleIssues(exchange, admin, query, method);
        } else if (parts.length == 3 && "issues".equals(parts[0]) && "return".equals(parts[2])
                && "POST".equals(method)) {
            send(exchange, 200, dashboard.returnBook(id(parts[1])));
        } else if (parts.length == 1 && "fines".equals(parts[0]) && "GET".equals(method)) {
            send(exchange, 200, Map.of("fines", dashboard.fines(), "dailyRate", dashboard.fineRate()));
        } else if (parts.length == 3 && "fines".equals(parts[0]) && "payments".equals(parts[2])
                && "POST".equals(method)) {
            handlePayment(exchange, id(parts[1]));
        } else if (parts.length == 1 && "notifications".equals(parts[0])) {
            handleNotifications(exchange, query, method);
        } else if (parts.length == 3 && "notifications".equals(parts[0]) && "requeue".equals(parts[2])
                && "POST".equals(method)) {
            dashboard.requeueNotification(id(parts[1]));
            send(exchange, 200, Map.of("message", "Notification returned to the pending queue."));
        } else if (parts.length == 3 && "notifications".equals(parts[0]) && "send".equals(parts[2])
                && "POST".equals(method)) {
            handleSingleNotificationDelivery(exchange, id(parts[1]));
        } else if (parts.length == 1 && "profile".equals(parts[0])) {
            handleProfile(exchange, admin.userId(), method);
        } else if (parts.length == 2 && "settings".equals(parts[0]) && "fine-rate".equals(parts[1])) {
            handleFineRate(exchange, admin.userId(), method);
        } else {
            send(exchange, 404, Map.of("message", "Admin API route not found."));
        }
    }

    private void handleSingleNotificationDelivery(HttpExchange exchange, long notificationId) throws IOException,
            SQLException {
        SingleDeliveryResult result = notificationDelivery.deliverPendingNotification(notificationId);
        SingleDeliveryStatus status = result.status();
        if (status == SingleDeliveryStatus.SENT) {
            send(exchange, 200, Map.of(
                    "deliveryStatus", "sent",
                    "message", "The selected notification was sent."
            ));
        } else if (status == SingleDeliveryStatus.FAILED) {
            send(exchange, 502, Map.of(
                    "deliveryStatus", "failed",
                    "message", result.error()
            ));
        } else if (status == SingleDeliveryStatus.NOT_FOUND) {
            send(exchange, 404, Map.of("message", "Notification not found."));
        } else if (status == SingleDeliveryStatus.NOT_DUE) {
            send(exchange, 409, Map.of("message", "The selected notification is not scheduled for delivery yet."));
        } else {
            send(exchange, 409, Map.of(
                    "message", "Only pending notifications can be sent. Requeue a failed notification first."
            ));
        }
    }

    private void handleBooks(HttpExchange exchange, Map<String, String> query, String method)
            throws IOException, SQLException {
        if ("GET".equals(method)) {
            boolean includeArchived = Boolean.parseBoolean(query.getOrDefault("includeArchived", "false"));
            send(exchange, 200, Map.of(
                    "books", dashboard.books(query.getOrDefault("q", ""), includeArchived)
            ));
            return;
        }
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        JsonNode body = readJson(exchange);
        long bookId = dashboard.addBook(
                optionalText(body, "isbn", 20),
                requiredText(body, "title", 250),
                requiredText(body, "author", 200),
                optionalText(body, "publisher", 200),
                optionalText(body, "category", 100),
                optionalInteger(body, "publicationYear", 1000, 2100),
                boundedInteger(body, "totalCopies", 1, 10000)
        );
        send(exchange, 201, Map.of("bookId", bookId, "message", "Book added."));
    }

    private void handleBook(HttpExchange exchange, String rawId, Map<String, String> query, String method)
            throws IOException, SQLException {
        long bookId = id(rawId);
        if ("PUT".equals(method)) {
            JsonNode body = readJson(exchange);
            dashboard.updateBook(
                    bookId,
                    optionalText(body, "isbn", 20),
                    requiredText(body, "title", 250),
                    requiredText(body, "author", 200),
                    optionalText(body, "publisher", 200),
                    optionalText(body, "category", 100),
                    optionalInteger(body, "publicationYear", 1000, 2100),
                    boundedInteger(body, "totalCopies", 1, 10000)
            );
            send(exchange, 200, Map.of("message", "Book updated."));
        } else if ("DELETE".equals(method)) {
            if (Boolean.parseBoolean(query.getOrDefault("permanent", "false"))) {
                dashboard.permanentlyDeleteArchivedBook(bookId);
                send(exchange, 200, Map.of("message", "Archived book permanently deleted."));
            } else {
                dashboard.setBookArchived(bookId, true);
                send(exchange, 200, Map.of("message", "Book archived; issue history was preserved."));
            }
        } else {
            methodNotAllowed(exchange, "PUT, DELETE");
        }
    }

    private void handleStudent(HttpExchange exchange, long studentId) throws IOException, SQLException {
        JsonNode body = readJson(exchange);
        String status = requiredText(body, "accountStatus", 16).toLowerCase(Locale.ROOT);
        if (!STUDENT_STATUSES.contains(status)) {
            throw new IllegalArgumentException("Account status must be active, inactive or suspended.");
        }
        String email = requiredText(body, "email", 254);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Enter a valid student email address.");
        }
        dashboard.updateStudent(
                studentId,
                requiredText(body, "fullName", 150),
                requiredText(body, "usn", 40),
                email,
                requiredText(body, "phoneNumber", 30),
                status
        );
        send(exchange, 200, Map.of("message", "Student account updated."));
    }

    private void handleStudentPasswordReset(HttpExchange exchange, long studentId)
            throws IOException, SQLException {
        JsonNode body = readJson(exchange);
        char[] newPassword = requiredPassword(body, "newPassword");
        char[] confirmation = null;
        try {
            confirmation = requiredPassword(body, "confirmNewPassword");
            if (!Arrays.equals(newPassword, confirmation)) {
                throw new IllegalArgumentException("The new password and confirmation do not match.");
            }
            String passwordHash = PasswordUtil.hashPassword(newPassword);
            studentPasswordReset.reset(studentId, passwordHash);
            send(exchange, 200, Map.of("message", "Student password reset successfully."));
        } finally {
            Arrays.fill(newPassword, '\0');
            if (confirmation != null) {
                Arrays.fill(confirmation, '\0');
            }
        }
    }

    private void handleStudents(HttpExchange exchange, Map<String, String> query, String method)
            throws IOException, SQLException {
        if ("GET".equals(method)) {
            send(exchange, 200, Map.of("students", dashboard.students(query.getOrDefault("q", ""))));
            return;
        }
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }

        JsonNode body = readJson(exchange);
        String fullName = requiredText(body, "fullName", 150);
        String usn = requiredText(body, "usn", 40).toUpperCase(Locale.ROOT);
        String email = requiredText(body, "email", 254).toLowerCase(Locale.ROOT);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Enter a valid student email address.");
        }
        String phoneNumber = requiredText(body, "phoneNumber", 30);
        char[] password = requiredPassword(body);
        String passwordHash;
        try {
            passwordHash = PasswordUtil.hashPassword(password);
        } finally {
            Arrays.fill(password, '\0');
        }

        long studentId = dashboard.createStudent(fullName, usn, email, phoneNumber, passwordHash);
        send(exchange, 201, Map.of("studentId", studentId, "message", "Student account created."));
    }

    private void handleIssues(
            HttpExchange exchange,
            AuthenticatedUser admin,
            Map<String, String> query,
            String method
    ) throws IOException, SQLException {
        if ("GET".equals(method)) {
            send(exchange, 200, Map.of("issues", dashboard.issues(query.getOrDefault("q", ""))));
            return;
        }
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        JsonNode body = readJson(exchange);
        long studentId = positiveLong(body, "studentId");
        long bookId = positiveLong(body, "bookId");
        LocalDate dueDate;
        try {
            dueDate = LocalDate.parse(requiredText(body, "dueDate", 10));
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Due date must use YYYY-MM-DD.");
        }
        if (dueDate.isBefore(LocalDate.now())) {
            throw new IllegalArgumentException("Due date cannot be in the past.");
        }
        long issueId = dashboard.issueBook(studentId, bookId, admin.userId(), dueDate);
        send(exchange, 201, Map.of("issueId", issueId, "message", "Book issued."));
    }

    private void handlePayment(HttpExchange exchange, long fineId) throws IOException, SQLException {
        JsonNode body = readJson(exchange);
        BigDecimal amount = decimal(body, "amount");
        if (amount.signum() <= 0 || amount.precision() > 10) {
            throw new IllegalArgumentException("Payment amount must be greater than zero and within the supported range.");
        }
        try {
            amount = amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Payment amount can have at most two decimal places.");
        }
        String method = requiredText(body, "paymentMethod", 40).toLowerCase(Locale.ROOT);
        if (!PAYMENT_METHODS.contains(method)) {
            throw new IllegalArgumentException("Payment method must be cash, bank_transfer, card or other.");
        }
        send(exchange, 201, dashboard.recordPayment(fineId, amount, method));
    }

    private void handleNotifications(HttpExchange exchange, Map<String, String> query, String method)
            throws IOException, SQLException {
        if ("GET".equals(method)) {
            String status = query.getOrDefault("status", "");
            if (!status.isEmpty() && !Set.of("pending", "sent", "failed").contains(status)) {
                throw new IllegalArgumentException("Status must be pending, sent or failed.");
            }
            boolean deliveryEnabled = EmailDeliverySettings.isEnabled();
            send(exchange, 200, Map.of(
                    "notifications", dashboard.notifications(status),
                    "deliveryEnabled", deliveryEnabled,
                    "deliveryMessage", deliveryEnabled
                            ? "Automatic delivery is enabled. Pending notifications are processed by the hourly scheduler."
                            : "EMAIL_DELIVERY_ENABLED is false. Notifications are saved as Pending and are not sent."
            ));
            return;
        }
        if (!"POST".equals(method)) {
            methodNotAllowed(exchange, "GET, POST");
            return;
        }
        JsonNode body = readJson(exchange);
        String type = requiredText(body, "notificationType", 24).toLowerCase(Locale.ROOT);
        if (!NOTIFICATION_TYPES.contains(type)) {
            throw new IllegalArgumentException("Choose a supported notification type.");
        }
        long studentId = positiveLong(body, "studentId");
        Long issueId = nullablePositiveLong(body, "issueId");
        long notificationId = dashboard.createNotification(
                studentId,
                issueId,
                type,
                requiredText(body, "subject", 250),
                requiredText(body, "body", 10000)
        );
        send(exchange, 201, Map.of(
                "notificationId", notificationId,
                "deliveryStatus", "pending",
                "message", "Notification saved as pending. SMTP delivery is not enabled in this phase."
        ));
    }

    private void handleProfile(HttpExchange exchange, long adminId, String method)
            throws IOException, SQLException {
        if ("GET".equals(method)) {
            send(exchange, 200, dashboard.profile(adminId));
            return;
        }
        if (!"PUT".equals(method)) {
            methodNotAllowed(exchange, "GET, PUT");
            return;
        }
        JsonNode body = readJson(exchange);
        String email = requiredText(body, "email", 254);
        if (!EMAIL_PATTERN.matcher(email).matches()) {
            throw new IllegalArgumentException("Enter a valid admin email address.");
        }
        dashboard.updateProfile(
                adminId,
                requiredText(body, "fullName", 150),
                requiredText(body, "username", 80),
                email
        );
        send(exchange, 200, Map.of("message", "Admin profile updated."));
    }

    private void handleFineRate(HttpExchange exchange, long adminId, String method)
            throws IOException, SQLException {
        if ("GET".equals(method)) {
            BigDecimal rate = fineRateSettings.fineRate();
            send(exchange, 200, rate == null
                    ? Map.of("dailyRate", "")
                    : Map.of("dailyRate", rate));
            return;
        }
        if (!"PUT".equals(method)) {
            methodNotAllowed(exchange, "GET, PUT");
            return;
        }
        BigDecimal rate = decimal(readJson(exchange), "dailyRate");
        if (rate.signum() < 0) {
            throw new IllegalArgumentException("Daily fine rate must be a non-negative amount.");
        }
        BigDecimal normalizedRate = rate.stripTrailingZeros();
        if (normalizedRate.scale() > 2
                || normalizedRate.scale() < -8
                || normalizedRate.precision() - normalizedRate.scale() > 8) {
            throw new IllegalArgumentException(
                    "Daily fine rate must be within INR 0.00 to INR 99,999,999.99 with at most two decimal places."
            );
        }
        try {
            rate = normalizedRate.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Daily fine rate can have at most two decimal places.");
        }
        fineRateSettings.setFineRate(adminId, rate);
        send(exchange, 200, Map.of("dailyRate", rate, "message", "Daily fine rate saved."));
    }

    private JsonNode readJson(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null
                || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
            throw new AdminDashboardException(415, "Send dashboard changes as application/json.");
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

    private void send(HttpExchange exchange, int status, Object body) throws IOException {
        HttpResponses.sendJson(exchange, status, json.writeValueAsString(body));
    }

    private void methodNotAllowed(HttpExchange exchange, String allowed) throws IOException {
        exchange.getResponseHeaders().set("Allow", allowed);
        send(exchange, 405, Map.of("message", "Method not allowed."));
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

    private static long id(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // Return the same validation message for malformed IDs.
        }
        throw new IllegalArgumentException("The requested record ID is invalid.");
    }

    private static long positiveLong(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || !value.canConvertToLong() || value.longValue() <= 0) {
            throw new IllegalArgumentException(field + " must be a positive whole number.");
        }
        return value.longValue();
    }

    private static Long nullablePositiveLong(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.canConvertToLong() || value.longValue() <= 0) {
            throw new IllegalArgumentException(field + " must be a positive whole number.");
        }
        return value.longValue();
    }

    private static int boundedInteger(JsonNode body, String field, int minimum, int maximum) {
        JsonNode value = body.get(field);
        if (value == null || !value.canConvertToInt()
                || value.intValue() < minimum || value.intValue() > maximum) {
            throw new IllegalArgumentException(
                    field + " must be a whole number between " + minimum + " and " + maximum + "."
            );
        }
        return value.intValue();
    }

    private static Integer optionalInteger(JsonNode body, String field, int minimum, int maximum) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            return null;
        }
        if (!value.canConvertToInt() || value.intValue() < minimum || value.intValue() > maximum) {
            throw new IllegalArgumentException(field + " must be between " + minimum + " and " + maximum + ".");
        }
        return value.intValue();
    }

    private static BigDecimal decimal(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull() || !value.isNumber()) {
            throw new IllegalArgumentException(field + " must be a valid number.");
        }
        return value.decimalValue();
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

    private static char[] requiredPassword(JsonNode body, String field) {
        String label = switch (field) {
            case "password" -> "Password";
            case "newPassword" -> "New Password";
            case "confirmNewPassword" -> "Confirm New Password";
            default -> field;
        };
        JsonNode value = body.get(field);
        if (value == null || !value.isTextual()) {
            throw new IllegalArgumentException(label + " is required.");
        }
        String password = value.asText();
        if (password.length() < 8 || password.length() > 1024) {
            throw new IllegalArgumentException(label + " must be between 8 and 1024 characters.");
        }
        return password.toCharArray();
    }

    private static char[] requiredPassword(JsonNode body) {
        return requiredPassword(body, "password");
    }

    private static String optionalText(JsonNode body, String field, int maximumLength) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(field + " must be text.");
        }
        String text = value.asText().strip();
        if (text.length() > maximumLength) {
            throw new IllegalArgumentException(field + " must be at most " + maximumLength + " characters.");
        }
        return text;
    }

    private static int sqlStatus(SQLException exception) {
        String state = exception.getSQLState();
        if ("23505".equals(state)) {
            return 409;
        }
        if ("23503".equals(state)) {
            return 409;
        }
        if ("23514".equals(state) || (state != null && state.startsWith("22"))) {
            return 400;
        }
        return 500;
    }

    private static String sqlMessage(SQLException exception) {
        String state = exception.getSQLState();
        if ("23505".equals(state)) {
            return "A record already uses one of those unique values.";
        }
        if ("23503".equals(state)) {
            return "The requested change conflicts with related library records.";
        }
        if ("23514".equals(state) || (state != null && state.startsWith("22"))) {
            return "One or more values do not meet the database constraints.";
        }
        return "The database operation failed. Check the server log for details.";
    }

    @FunctionalInterface
    interface StudentPasswordReset {
        void reset(long studentId, String passwordHash) throws SQLException;
    }
}
