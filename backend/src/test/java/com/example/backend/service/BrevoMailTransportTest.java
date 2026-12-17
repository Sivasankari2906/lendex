package com.example.backend.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Checks the Brevo request against a local stub server on 127.0.0.1. Nothing reaches api.brevo.com. */
@ExtendWith(OutputCaptureExtension.class)
class BrevoMailTransportTest {

    static final String KEY = "fake-brevo-key-for-test";

    HttpServer server;
    final AtomicReference<String> method = new AtomicReference<>();
    final AtomicReference<String> path = new AtomicReference<>();
    final AtomicReference<String> apiKey = new AtomicReference<>();
    final AtomicReference<String> accept = new AtomicReference<>();
    final AtomicReference<String> contentType = new AtomicReference<>();
    final AtomicReference<String> body = new AtomicReference<>();
    volatile int status = 201;
    volatile long delayMs = 0;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            method.set(ex.getRequestMethod());
            path.set(ex.getRequestURI().getPath());
            apiKey.set(ex.getRequestHeaders().getFirst("api-key"));
            accept.set(ex.getRequestHeaders().getFirst("accept"));
            contentType.set(ex.getRequestHeaders().getFirst("content-type"));
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (delayMs > 0) {
                try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { }
            }
            byte[] out = "{\"messageId\":\"<1@x>\"}".getBytes(StandardCharsets.UTF_8);
            try {
                ex.sendResponseHeaders(status, out.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(out); }
            } catch (IOException ignored) { /* client gave up (timeout test) */ }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private BrevoMailTransport transport() {
        return new BrevoMailTransport(KEY, "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Test
    void postsTheDocumentedRequest() throws Exception {
        assertTrue(transport().send("sender@example.com", "to@example.com", "Hello", "Code 123456"));
        assertEquals("POST", method.get());
        assertEquals("/v3/smtp/email", path.get());
        assertEquals(KEY, apiKey.get());
        assertTrue(accept.get().contains("application/json"));
        assertTrue(contentType.get().startsWith("application/json"));
        JsonNode j = new ObjectMapper().readTree(body.get());
        assertEquals("Lendex", j.at("/sender/name").asText());
        assertEquals("sender@example.com", j.at("/sender/email").asText());
        assertEquals(1, j.get("to").size());
        assertEquals("to@example.com", j.at("/to/0/email").asText());
        assertEquals("Hello", j.get("subject").asText());
        assertEquals("Code 123456", j.get("textContent").asText());
    }

    @Test
    void clientAndServerErrorsReturnFalse() {
        for (int s : new int[] { 400, 401, 403, 429, 500, 503 }) {
            status = s;
            assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"), "status " + s);
        }
    }

    @Test
    void timeoutReturnsFalse() {
        delayMs = 12_000;
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
    }

    @Test
    void connectionRefusedReturnsFalse() {
        server.stop(0);
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
    }

    @Test
    void neverLogsTheKeyOrTheMessage(CapturedOutput out) {
        status = 401;
        assertFalse(transport().send("a@example.com", "b@example.com", "Subj", "Secret body 654321"));
        assertFalse(out.getAll().contains(KEY));
        assertFalse(out.getAll().contains("654321"));
    }
}
