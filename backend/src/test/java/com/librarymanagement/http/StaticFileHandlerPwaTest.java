package com.librarymanagement.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.librarymanagement.LibraryServer;
import com.librarymanagement.auth.SessionManager;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaticFileHandlerPwaTest {
    private static final Path FRONTEND_ROOT = Path.of("..", "frontend");
    private final HttpClient client = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        server = LibraryServer.createServer(0, FRONTEND_ROOT, new SessionManager());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void servesManifestWithInstallMetadataAndAllIconSizes() throws Exception {
        HttpResponse<String> response = get("/manifest.json");

        assertEquals(200, response.statusCode());
        assertEquals("application/manifest+json; charset=utf-8",
                response.headers().firstValue("Content-Type").orElse(""));
        JsonNode manifest = json.readTree(response.body());
        assertEquals("Library Management System", manifest.path("name").asText());
        assertEquals("Library", manifest.path("short_name").asText());
        assertEquals("/", manifest.path("start_url").asText());
        assertEquals("/", manifest.path("scope").asText());
        assertEquals("standalone", manifest.path("display").asText());
        assertIcon(manifest, "192x192", "any");
        assertIcon(manifest, "512x512", "any");
        assertIcon(manifest, "192x192", "maskable");
        assertIcon(manifest, "512x512", "maskable");
    }

    @Test
    void servesRootScopedWorkerAndOfflineFallbackWithCorrectTypes() throws Exception {
        HttpResponse<String> worker = get("/sw.js");
        assertEquals(200, worker.statusCode());
        assertEquals("text/javascript; charset=utf-8",
                worker.headers().firstValue("Content-Type").orElse(""));
        assertEquals("/", worker.headers().firstValue("Service-Worker-Allowed").orElse(""));
        assertTrue(worker.body().contains("url.pathname.startsWith(\"/api/\")"));
        assertTrue(worker.body().contains("request.mode === \"navigate\""));

        HttpResponse<String> registration = get("/pwa.js");
        assertEquals(200, registration.statusCode());
        assertTrue(registration.body().contains("navigator.serviceWorker.register(\"/sw.js\""));

        HttpResponse<String> offline = get("/offline.html");
        assertEquals(200, offline.statusCode());
        assertTrue(offline.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
        assertTrue(offline.body().contains("No book issues, returns, payments"));
    }

    @Test
    void allExistingPagesReferenceTheManifestAndRegisterTheWorker() throws Exception {
        List<Path> pages = List.of(
                Path.of("index.html"),
                Path.of("login", "index.html"),
                Path.of("login", "admin.html"),
                Path.of("login", "student.html"),
                Path.of("dashboard", "admin.html"),
                Path.of("dashboard", "student.html")
        );

        for (Path page : pages) {
            String html = Files.readString(FRONTEND_ROOT.resolve(page));
            assertTrue(html.contains("href=\"/manifest.json\""), page.toString());
            assertTrue(html.contains("src=\"/pwa.js\""), page.toString());
        }
    }

    private void assertIcon(JsonNode manifest, String dimensions, String purpose) throws Exception {
        JsonNode icon = null;
        for (JsonNode candidate : manifest.path("icons")) {
            if (dimensions.equals(candidate.path("sizes").asText())
                    && purpose.equals(candidate.path("purpose").asText())) {
                icon = candidate;
                break;
            }
        }
        assertTrue(icon != null, "Manifest is missing " + dimensions + " " + purpose + " icons.");
        HttpResponse<byte[]> response = getBytes(icon.path("src").asText());
        assertEquals(200, response.statusCode());
        assertEquals("image/png", response.headers().firstValue("Content-Type").orElse(""));
        byte[] image = response.body();
        assertEquals(0x89, image[0] & 0xff);
        ByteBuffer pngHeader = ByteBuffer.wrap(image, 16, 8);
        int size = Integer.parseInt(dimensions.substring(0, dimensions.indexOf('x')));
        assertEquals(size, pngHeader.getInt());
        assertEquals(size, pngHeader.getInt());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
    }

    private HttpResponse<byte[]> getBytes(String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray()
        );
    }
}
