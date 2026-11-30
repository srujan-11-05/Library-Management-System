package com.librarymanagement.http;

import com.librarymanagement.auth.PasswordUtil;
import com.librarymanagement.auth.SessionManager;
import com.librarymanagement.dao.AdminDashboardDAO;
import com.librarymanagement.dao.FineRateSettingsRepository;
import com.librarymanagement.email.NotificationDeliveryRepository;
import com.librarymanagement.email.NotificationDeliveryService;
import com.librarymanagement.model.AuthenticatedUser;
import com.librarymanagement.model.UserRole;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminApiAccessTest {
    private HttpServer server;
    private ExecutorService executor;
    private SessionManager sessions;
    private HttpClient client;
    private String baseUrl;
    private AtomicLong resetStudentId;
    private AtomicReference<String> resetPasswordHash;
    private FakeFineRateSettings fineRateSettings;

    @BeforeEach
    void startServer() throws Exception {
        sessions = new SessionManager();
        resetStudentId = new AtomicLong();
        resetPasswordHash = new AtomicReference<>();
        fineRateSettings = new FakeFineRateSettings();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        NotificationDeliveryRepository notificationRepository = new NoopNotificationRepository();
        NotificationDeliveryService notificationDelivery =
                new NotificationDeliveryService(notificationRepository, (recipient, subject, plain, html) -> { });
        server.createContext("/api/admin", new AdminApiHandler(
                sessions,
                new AdminDashboardDAO(),
                notificationDelivery,
                (studentId, passwordHash) -> {
                    resetStudentId.set(studentId);
                    resetPasswordHash.set(passwordHash);
                },
                fineRateSettings
        ));
        executor = Executors.newFixedThreadPool(2);
        server.setExecutor(executor);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
        if (executor != null) {
            executor.shutdown();
        }
    }

    @Test
    void requiresAnAuthenticatedAdministratorForDashboardApis() throws Exception {
        assertEquals(401, get("/api/admin/overview", null).statusCode());
        assertEquals(401, get("/api/admin/settings/fine-rate", null).statusCode());
        assertEquals(401, put(
                "/api/admin/settings/fine-rate", null, "{\"dailyRate\":0}"
        ).statusCode());

        String studentSession = sessions.createSession(
                new AuthenticatedUser(7, "Student", UserRole.STUDENT)
        );
        assertEquals(403, get("/api/admin/overview", studentSession).statusCode());
        assertEquals(403, get("/api/admin/settings/fine-rate", studentSession).statusCode());
        assertEquals(403, put(
                "/api/admin/settings/fine-rate", studentSession, "{\"dailyRate\":0}"
        ).statusCode());
        assertEquals(0, fineRateSettings.saveCalls);

        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );
        assertEquals(404, get("/api/admin/not-a-route", adminSession).statusCode());
        assertEquals(200, get("/api/admin/settings/fine-rate", adminSession).statusCode());
    }

    @Test
    void administratorsCanReadAndUpdateDailyFineRate() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );

        HttpResponse<String> current = get("/api/admin/settings/fine-rate", adminSession);
        HttpResponse<String> updated = put(
                "/api/admin/settings/fine-rate", adminSession, "{\"dailyRate\":7.25}"
        );

        assertEquals(200, current.statusCode());
        assertTrue(current.body().contains("\"dailyRate\":5.00"));
        assertEquals(200, updated.statusCode());
        assertTrue(updated.body().contains("\"dailyRate\":7.25"));
        assertEquals(1, fineRateSettings.updatedByAdminId);
        assertEquals(new BigDecimal("7.25"), fineRateSettings.savedRate);
        assertEquals(1, fineRateSettings.saveCalls);
    }

    @Test
    void acceptsZeroDailyRateWithoutCreatingFineRows() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );

        HttpResponse<String> response = put(
                "/api/admin/settings/fine-rate", adminSession, "{\"dailyRate\":0}"
        );

        assertEquals(200, response.statusCode());
        assertEquals(new BigDecimal("0.00"), fineRateSettings.savedRate);
        assertTrue(response.body().contains("\"dailyRate\":0.00"));
    }

    @Test
    void rejectsNegativeExcessPrecisionAndOutOfRangeDailyRates() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );

        assertEquals(400, put(
                "/api/admin/settings/fine-rate", adminSession, "{\"dailyRate\":-0.01}"
        ).statusCode());
        assertEquals(400, put(
                "/api/admin/settings/fine-rate", adminSession, "{\"dailyRate\":1.001}"
        ).statusCode());
        assertEquals(400, put(
                "/api/admin/settings/fine-rate", adminSession, "{\"dailyRate\":100000000}"
        ).statusCode());
        assertEquals(0, fineRateSettings.saveCalls);
    }

    @Test
    void rejectsCrossOriginStateChangingAdminRequests() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/admin/profile"))
                .header("Cookie", SessionManager.COOKIE_NAME + "=" + adminSession)
                .header("Origin", "https://untrusted.example")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"fullName\":\"Changed\"}"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(403, response.statusCode());
    }

    @Test
    void selectedNotificationDeliveryRequiresAnAdministrator() throws Exception {
        assertEquals(401, post("/api/admin/notifications/42/send", null, "{}").statusCode());

        String studentSession = sessions.createSession(
                new AuthenticatedUser(7, "Student", UserRole.STUDENT)
        );
        assertEquals(403, post("/api/admin/notifications/42/send", studentSession, "{}").statusCode());
    }

    @Test
    void validatesStudentRegistrationFieldsBeforeCallingTheDatabase() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );

        HttpResponse<String> missingFields = post("/api/admin/students", adminSession, "{}");
        assertEquals(400, missingFields.statusCode());
        assertTrue(missingFields.body().contains("fullName is required"));

        HttpResponse<String> shortPassword = post(
                "/api/admin/students",
                adminSession,
                """
                        {
                          "fullName": "Test Student",
                          "usn": "TEST001",
                          "email": "test@example.com",
                          "phoneNumber": "1234567890",
                          "password": "short"
                        }
                        """
        );
        assertEquals(400, shortPassword.statusCode());
        assertTrue(shortPassword.body().contains("Password must be between 8 and 1024 characters."));
    }

    @Test
    void resetsOnlySelectedStudentPasswordUsingPbkdf2Hash() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );
        String newPassword = "a-secure-new-password";

        HttpResponse<String> response = post(
                "/api/admin/students/19/reset-password",
                adminSession,
                """
                        {
                          "newPassword": "a-secure-new-password",
                          "confirmNewPassword": "a-secure-new-password"
                        }
                        """
        );

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("reset successfully"));
        assertEquals(19, resetStudentId.get());
        String passwordHash = resetPasswordHash.get();
        assertTrue(passwordHash.startsWith("pbkdf2-sha256$"));
        assertFalse(passwordHash.contains(newPassword));
        char[] password = newPassword.toCharArray();
        try {
            assertTrue(PasswordUtil.verifyPassword(password, passwordHash));
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }

    @Test
    void resetPasswordEndpointRequiresAnAdministrator() throws Exception {
        assertEquals(401, post(
                "/api/admin/students/19/reset-password",
                null,
                "{\"newPassword\":\"valid-password\",\"confirmNewPassword\":\"valid-password\"}"
        ).statusCode());
        String studentSession = sessions.createSession(
                new AuthenticatedUser(7, "Student", UserRole.STUDENT)
        );
        assertEquals(403, post(
                "/api/admin/students/19/reset-password",
                studentSession,
                "{\"newPassword\":\"valid-password\",\"confirmNewPassword\":\"valid-password\"}"
        ).statusCode());
        assertEquals(0, resetStudentId.get());
        assertNull(resetPasswordHash.get());
    }

    @Test
    void rejectsMismatchedPasswordConfirmationWithoutResetting() throws Exception {
        String adminSession = sessions.createSession(
                new AuthenticatedUser(1, "Admin", UserRole.ADMIN)
        );

        HttpResponse<String> response = post(
                "/api/admin/students/19/reset-password",
                adminSession,
                """
                        {
                          "newPassword": "a-secure-new-password",
                          "confirmNewPassword": "a-different-password"
                        }
                        """
        );

        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("do not match"));
        assertEquals(0, resetStudentId.get());
        assertNull(resetPasswordHash.get());
    }

    private HttpResponse<String> get(String path, String sessionId) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET();
        if (sessionId != null) {
            request.header("Cookie", SessionManager.COOKIE_NAME + "=" + sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String sessionId, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) {
            request.header("Cookie", SessionManager.COOKIE_NAME + "=" + sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> put(String path, String sessionId, String json) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json));
        if (sessionId != null) {
            request.header("Cookie", SessionManager.COOKIE_NAME + "=" + sessionId);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static final class FakeFineRateSettings implements FineRateSettingsRepository {
        private BigDecimal currentRate = new BigDecimal("5.00");
        private BigDecimal savedRate;
        private long updatedByAdminId;
        private int saveCalls;

        @Override
        public BigDecimal fineRate() {
            return currentRate;
        }

        @Override
        public void setFineRate(long adminId, BigDecimal rate) {
            updatedByAdminId = adminId;
            savedRate = rate;
            currentRate = rate;
            saveCalls++;
        }
    }

    private static final class NoopNotificationRepository implements NotificationDeliveryRepository {
        @Override
        public DeliverySummary deliverPendingBatch(int batchSize, DeliveryAttempt deliveryAttempt) {
            return new DeliverySummary(0, 0, 0);
        }

        @Override
        public SingleDeliveryResult deliverPendingNotification(long notificationId, DeliveryAttempt deliveryAttempt)
                throws SQLException {
            return new SingleDeliveryResult(SingleDeliveryStatus.NOT_FOUND, null);
        }
    }
}
