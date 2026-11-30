package com.librarymanagement.http;

import com.librarymanagement.LibraryServer;
import com.librarymanagement.auth.SessionManager;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdminDashboardRouteTest {

    @Test
    void registersTheOverviewRouteOnTheLibraryServer() throws Exception {
        HttpServer server = LibraryServer.createServer(
                0,
                Path.of("..", "frontend"),
                new SessionManager()
        );

        server.start();

        try {
            String host = "127.0.0.1";

            HttpRequest request = HttpRequest.newBuilder(
                    URI.create("http://" + host + ":" +
                            server.getAddress().getPort() +
                            "/api/admin/overview")
            ).GET().build();

            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(401, response.statusCode());
            assertEquals(
                    "application/json; charset=utf-8",
                    response.headers().firstValue("Content-Type").orElse("")
            );

        } finally {
            server.stop(0);
        }
    }

    @Test
    void registersTheStudentApiOnTheLibraryServer() throws Exception {
        HttpServer server = LibraryServer.createServer(
                0,
                Path.of("..", "frontend"),
                new SessionManager()
        );

        server.start();

        try {
            String host = "127.0.0.1";

            HttpRequest request = HttpRequest.newBuilder(
                    URI.create("http://" + host + ":" +
                            server.getAddress().getPort() +
                            "/api/student/dashboard")
            ).GET().build();

            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(401, response.statusCode());
            assertEquals(
                    "application/json; charset=utf-8",
                    response.headers().firstValue("Content-Type").orElse("")
            );

        } finally {
            server.stop(0);
        }
    }
}
