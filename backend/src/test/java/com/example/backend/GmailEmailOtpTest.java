package com.example.backend;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/** MAIL_PROVIDER=gmail with a stub token endpoint and Gmail API on 127.0.0.1: the OTP email goes through the Gmail API. */
@SpringBootTest
@AutoConfigureMockMvc
class GmailEmailOtpTest {

    static final HttpServer SERVER;
    static final List<String> RAWS = new CopyOnWriteArrayList<>();
    static final List<String> AUTH = new CopyOnWriteArrayList<>();
    static volatile int status = 200;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            SERVER.createContext("/token", ex -> {
                ex.getRequestBody().readAllBytes();
                reply(ex, 200, "{\"access_token\":\"fake-otp-access\",\"expires_in\":3600}");
            });
            SERVER.createContext("/gmail/v1/users/me/messages/send", ex -> {
                AUTH.add(String.valueOf(ex.getRequestHeaders().getFirst("authorization")));
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                try {
                    RAWS.add(new ObjectMapper().readTree(body).get("raw").asText());
                } catch (Exception e) {
                    RAWS.add("unparsable");
                }
                reply(ex, status, "{\"id\":\"abc\"}");
            });
            SERVER.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange ex, int s, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(s, out.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(out); }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        r.add("lendex.mail.provider", () -> "gmail");
        r.add("lendex.mail.gmail.client-id", () -> "fake-client-id");
        r.add("lendex.mail.gmail.client-secret", () -> "fake-client-secret");
        r.add("lendex.mail.gmail.refresh-token", () -> "fake-refresh-token");
        r.add("lendex.mail.gmail.token-url", () -> base + "/token");
        r.add("lendex.mail.gmail.api-base", () -> base);
        r.add("lendex.mail.from", () -> "sender@example.com");
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired MockMvc mvc;

    @BeforeEach
    void reset() {
        RAWS.clear();
        AUTH.clear();
        status = 200;
    }

    @Test
    void otpIsEmailedThroughTheGmailApi() throws Exception {
        mvc.perform(post("/api/auth/send-otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"gmail1@example.com\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.channel").value("email"));
        assertEquals(1, RAWS.size());
        assertEquals("Bearer fake-otp-access", AUTH.get(0));
        MimeMessage m = new MimeMessage(Session.getInstance(new Properties()),
                new ByteArrayInputStream(Base64.getUrlDecoder().decode(RAWS.get(0))));
        assertEquals("gmail1@example.com", m.getAllRecipients()[0].toString());
        assertEquals("Lendex <sender@example.com>", m.getFrom()[0].toString());
        assertTrue(((String) m.getContent()).matches("(?s).*verification code is: \\d{6}.*"), (String) m.getContent());
    }

    @Test
    void gmailFailureGives503() throws Exception {
        status = 500;
        mvc.perform(post("/api/auth/send-otp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"gmail2@example.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Could not send the code")));
        assertEquals(1, RAWS.size());
    }
}
