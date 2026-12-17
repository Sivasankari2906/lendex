package com.example.backend;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.sun.net.httpserver.HttpServer;

/** MAIL_PROVIDER=brevo with a stub Brevo server on 127.0.0.1: the OTP email goes over HTTP(S) API, not SMTP. */
@SpringBootTest
@AutoConfigureMockMvc
class BrevoEmailOtpTest {

    static final HttpServer SERVER;
    static final List<String> BODIES = new CopyOnWriteArrayList<>();
    static final List<String> KEYS = new CopyOnWriteArrayList<>();
    static volatile int status = 201;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            SERVER.createContext("/v3/smtp/email", ex -> {
                KEYS.add(String.valueOf(ex.getRequestHeaders().getFirst("api-key")));
                BODIES.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] out = "{\"messageId\":\"<1@x>\"}".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(status, out.length);
                try (OutputStream os = ex.getResponseBody()) { os.write(out); }
            });
            SERVER.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("lendex.mail.provider", () -> "brevo");
        r.add("lendex.mail.brevo.api-key", () -> "test-brevo-key");
        r.add("lendex.mail.brevo.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired MockMvc mvc;

    @BeforeEach
    void reset() {
        BODIES.clear();
        KEYS.clear();
        status = 201;
    }

    @Test
    void otpIsEmailedThroughBrevo() throws Exception {
        mvc.perform(post("/api/auth/send-otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"brevo1@example.com\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.channel").value("email"));
        assertEquals(1, BODIES.size());
        assertEquals("test-brevo-key", KEYS.get(0));
        assertTrue(BODIES.get(0).contains("brevo1@example.com"));
        assertTrue(BODIES.get(0).matches("(?s).*verification code is: \\d{6}.*"), BODIES.get(0));
    }

    @Test
    void brevoFailureGives503() throws Exception {
        status = 500;
        mvc.perform(post("/api/auth/send-otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"brevo2@example.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Could not send the code")));
        assertEquals(1, BODIES.size());
    }
}
