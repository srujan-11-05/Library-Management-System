package com.librarymanagement.auth;

import com.librarymanagement.http.AuthHandler;
import com.librarymanagement.http.DashboardHandler;
import com.librarymanagement.model.AccountCredentials;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthenticationFlowTest {
    private static final String ADMIN_PASSWORD = testPassword();
    private static final String STUDENT_PASSWORD = testPassword();
    private static Map<String, AccountCredentials> adminAccounts;
    private static Map<String, AccountCredentials> studentAccounts;

    private HttpServer server;
    private ExecutorService executor;
    private SessionManager sessions;
    private HttpClient client;
    private String baseUrl;
    private MutableClock clock;
    private Path dashboardDirectory;

    @BeforeAll
    static void prepareAccounts() {
        adminAccounts = new HashMap<>();
        studentAccounts = new HashMap<>();
        String adminHash = hash(ADMIN_PASSWORD);
        String studentHash = hash(STUDENT_PASSWORD);

        addAccount(adminAccounts, new AccountCredentials(10, "Library Admin", adminHash, true),
                "libraryadmin", "admin@library.test");
        addAccount(adminAccounts, new AccountCredentials(11, "Inactive Admin", adminHash, false),
                "inactive@library.test");
        addAccount(studentAccounts, new AccountCredentials(20, "Library Student", studentHash, true),
                "STU-001", "student@library.test");
        addAccount(studentAccounts, new AccountCredentials(21, "Suspended Student", studentHash, false),
                "suspended@library.test");
    }

    @BeforeEach
    void startHttpServer() throws IOException {
        clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        sessions = new SessionManager(Duration.ofMinutes(30), clock);
        AuthenticationService authentication = new AuthenticationService(
                identifier -> find(adminAccounts, identifier),
                identifier -> find(studentAccounts, identifier)
        );
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        dashboardDirectory = Files.createTempDirectory("lms-auth-dashboard-test");
        Path adminPage = Files.writeString(dashboardDirectory.resolve("admin.html"), "<h1>Admin</h1>");
        Path studentPage = Files.writeString(dashboardDirectory.resolve("student.html"), "<h1>Student</h1>");
        server.createContext("/api/auth", new AuthHandler(authentication, sessions));
        server.createContext("/admin/dashboard", new DashboardHandler(
                sessions, UserRole.ADMIN, "/admin/dashboard", "/login/admin.html", adminPage
        ));
        server.createContext("/student/dashboard", new DashboardHandler(
                sessions, UserRole.STUDENT, "/student/dashboard", "/login/student.html", studentPage
        ));
        executor = Executors.newFixedThreadPool(4);
        server.setExecutor(executor);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopHttpServer() throws IOException {
        if (server != null) {
            server.stop(0);
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (dashboardDirectory != null) {
            try (var files = Files.list(dashboardDirectory)) {
                for (Path file : files.toList()) {
                    Files.deleteIfExists(file);
                }
            }
            Files.deleteIfExists(dashboardDirectory);
        }
    }

    @Test
    void validAdminAndStudentCredentialsCreateRoleSpecificSessions() throws Exception {
        HttpResponse<String> adminResponse = login("admin", "libraryadmin", ADMIN_PASSWORD);
        HttpResponse<String> studentResponse = login("student", "STU-001", STUDENT_PASSWORD);

        assertEquals(200, adminResponse.statusCode());
        assertTrue(adminResponse.body().contains("/admin/dashboard"));
        assertTrue(adminResponse.headers().firstValue("Set-Cookie").orElse("").contains("HttpOnly"));
        assertTrue(adminResponse.headers().firstValue("Set-Cookie").orElse("").contains("SameSite=Strict"));
        assertEquals(200, studentResponse.statusCode());
        assertTrue(studentResponse.body().contains("/student/dashboard"));

        HttpResponse<String> adminSession = get("/api/auth/session", cookie(adminResponse));
        HttpResponse<String> studentSession = get("/api/auth/session", cookie(studentResponse));
        assertTrue(adminSession.body().contains("\"role\":\"admin\""));
        assertTrue(studentSession.body().contains("\"role\":\"student\""));
    }

    @Test
    void invalidPasswordInactiveAdminAndSuspendedStudentAreRejected() throws Exception {
        HttpResponse<String> invalidPassword = login("admin", "libraryadmin", "wrong password");
        HttpResponse<String> inactiveAdmin = login("admin", "inactive@library.test", ADMIN_PASSWORD);
        HttpResponse<String> suspendedStudent = login("student", "suspended@library.test", STUDENT_PASSWORD);

        assertEquals(401, invalidPassword.statusCode());
        assertEquals(401, inactiveAdmin.statusCode());
        assertEquals(401, suspendedStudent.statusCode());
        assertFalse(invalidPassword.headers().firstValue("Set-Cookie").isPresent());
        assertFalse(inactiveAdmin.headers().firstValue("Set-Cookie").isPresent());
        assertFalse(suspendedStudent.headers().firstValue("Set-Cookie").isPresent());
    }

    @Test
    void dashboardRoutesRequireTheMatchingRole() throws Exception {
        HttpResponse<String> adminLogin = login("admin", "libraryadmin", ADMIN_PASSWORD);
        HttpResponse<String> studentLogin = login("student", "STU-001", STUDENT_PASSWORD);

        assertEquals(403, get("/admin/dashboard", cookie(studentLogin)).statusCode());
        assertEquals(403, get("/student/dashboard", cookie(adminLogin)).statusCode());
        HttpResponse<String> anonymous = get("/admin/dashboard", null);
        assertEquals(303, anonymous.statusCode());
        assertEquals("/login/admin.html", anonymous.headers().firstValue("Location").orElse(""));
    }

    @Test
    void expiredSessionCannotAccessSessionOrDashboard() throws Exception {
        HttpResponse<String> login = login("admin", "libraryadmin", ADMIN_PASSWORD);
        String sessionCookie = cookie(login);

        assertEquals(200, get("/api/auth/session", sessionCookie).statusCode());
        clock.advance(Duration.ofMinutes(30).plusNanos(1));
        assertEquals(401, get("/api/auth/session", sessionCookie).statusCode());
        assertEquals(303, get("/admin/dashboard", sessionCookie).statusCode());
    }

    @Test
    void logoutInvalidatesTheSessionAndExpiresItsCookie() throws Exception {
        HttpResponse<String> login = login("student", "student@library.test", STUDENT_PASSWORD);
        String sessionCookie = cookie(login);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/logout"))
                .header("Cookie", sessionCookie)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> logout = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(204, logout.statusCode());
        assertTrue(logout.headers().firstValue("Set-Cookie").orElse("").contains("Max-Age=0"));
        assertEquals(401, get("/api/auth/session", sessionCookie).statusCode());
    }

    private HttpResponse<String> login(String role, String identifier, String password) throws Exception {
        String body = "identifier=" + encode(identifier) + "&password=" + encode(password);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/" + role + "/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String sessionCookie) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET();
        if (sessionCookie != null) {
            request.header("Cookie", sessionCookie);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Optional<AccountCredentials> find(
            Map<String, AccountCredentials> accounts,
            String identifier
    ) {
        return Optional.ofNullable(accounts.get(identifier.toLowerCase(Locale.ROOT)));
    }

    private static void addAccount(
            Map<String, AccountCredentials> accounts,
            AccountCredentials account,
            String... identifiers
    ) {
        for (String identifier : identifiers) {
            accounts.put(identifier.toLowerCase(Locale.ROOT), account);
        }
    }

    private static String hash(String password) {
        char[] characters = password.toCharArray();
        try {
            return PasswordUtil.hashPassword(characters);
        } finally {
            java.util.Arrays.fill(characters, '\0');
        }
    }

    private static String testPassword() {
        return UUID.randomUUID() + "A!";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String cookie(HttpResponse<?> response) {
        return response.headers().firstValue("Set-Cookie")
                .orElseThrow(() -> new AssertionError("Expected login to set a session cookie."))
                .split(";", 2)[0];
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new IllegalArgumentException("Only UTC is supported in this test clock.");
            }
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }

        private void advance(Duration duration) {
            current = current.plus(duration);
        }
    }
}
