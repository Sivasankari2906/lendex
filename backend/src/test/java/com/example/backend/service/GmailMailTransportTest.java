package com.example.backend.service;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

/** Checks the Gmail API flow against local stub servers on 127.0.0.1. Nothing reaches Google. */
@ExtendWith(OutputCaptureExtension.class)
class GmailMailTransportTest {

    static final String CLIENT_ID = "fake-client-id";
    static final String CLIENT_SECRET = "fake-client-secret-for-test";
    static final String REFRESH = "fake-refresh-token-for-test";

    HttpServer server;
    final AtomicInteger tokenCalls = new AtomicInteger();
    final AtomicInteger sendCalls = new AtomicInteger();
    final List<String> tokenBodies = new CopyOnWriteArrayList<>();
    final List<String> tokenContentTypes = new CopyOnWriteArrayList<>();
    final List<String> authHeaders = new CopyOnWriteArrayList<>();
    final List<String> sendBodies = new CopyOnWriteArrayList<>();
    final List<String> sendPaths = new CopyOnWriteArrayList<>();
    final List<String> sendContentTypes = new CopyOnWriteArrayList<>();
    volatile int tokenStatus = 200;
    volatile String tokenResponse = null;
    volatile long expiresIn = 3600;
    volatile int sendStatus = 200;
    volatile String rejectToken = null; // a send with this bearer token gets 401

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", ex -> {
            int n = tokenCalls.incrementAndGet();
            tokenContentTypes.add(String.valueOf(ex.getRequestHeaders().getFirst("content-type")));
            tokenBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String out = tokenResponse != null ? tokenResponse
                    : "{\"access_token\":\"fake-access-" + n + "\",\"expires_in\":" + expiresIn + ",\"token_type\":\"Bearer\"}";
            reply(ex, tokenStatus, out);
        });
        server.createContext("/gmail/v1/users/me/messages/send", ex -> {
            sendCalls.incrementAndGet();
            sendPaths.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
            String auth = String.valueOf(ex.getRequestHeaders().getFirst("authorization"));
            authHeaders.add(auth);
            sendContentTypes.add(String.valueOf(ex.getRequestHeaders().getFirst("content-type")));
            sendBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int s = rejectToken != null && auth.equals("Bearer " + rejectToken) ? 401 : sendStatus;
            reply(ex, s, "{\"id\":\"abc\"}");
        });
        server.start();
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, out.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(out); }
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private GmailMailTransport transport() {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        return new GmailMailTransport(CLIENT_ID, CLIENT_SECRET, REFRESH, base + "/token", base);
    }

    private static Map<String, String> form(String body) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String kv : body.split("&")) {
            String[] p = kv.split("=", 2);
            m.put(URLDecoder.decode(p[0], StandardCharsets.UTF_8), URLDecoder.decode(p.length > 1 ? p[1] : "", StandardCharsets.UTF_8));
        }
        return m;
    }

    private MimeMessage parse(int i) throws Exception {
        String raw = new ObjectMapper().readTree(sendBodies.get(i)).get("raw").asText();
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(Base64.getUrlDecoder().decode(raw)));
    }

    @Test
    void tokenRequestCarriesTheDocumentedParameters() {
        assertTrue(transport().send("sender@example.com", "to@example.com", "Hello", "Code 123456"));
        assertEquals(1, tokenCalls.get());
        assertTrue(tokenContentTypes.get(0).startsWith("application/x-www-form-urlencoded"), tokenContentTypes.get(0));
        Map<String, String> f = form(tokenBodies.get(0));
        assertEquals(CLIENT_ID, f.get("client_id"));
        assertEquals(CLIENT_SECRET, f.get("client_secret"));
        assertEquals(REFRESH, f.get("refresh_token"));
        assertEquals("refresh_token", f.get("grant_type"));
        assertEquals(4, f.size());
    }

    @Test
    void sendUsesBearerTokenAndJsonPost() throws Exception {
        assertTrue(transport().send("sender@example.com", "to@example.com", "Hello", "Code 123456"));
        assertEquals("POST /gmail/v1/users/me/messages/send", sendPaths.get(0));
        assertEquals("Bearer fake-access-1", authHeaders.get(0));
        assertTrue(sendContentTypes.get(0).startsWith("application/json"));
        JsonNode j = new ObjectMapper().readTree(sendBodies.get(0));
        assertEquals(1, j.size());
        assertFalse(j.get("raw").asText().contains("="), "base64url without padding");
        assertFalse(j.get("raw").asText().matches(".*[+/].*"), "base64url alphabet");
    }

    @Test
    void rawIsAMimeMessageThatParsesBack() throws Exception {
        assertTrue(transport().send("sender@example.com", "to@example.com", "Hello", "Code 123456"));
        MimeMessage m = parse(0);
        assertEquals("Lendex <sender@example.com>", m.getFrom()[0].toString());
        assertEquals("to@example.com", m.getAllRecipients()[0].toString());
        assertEquals(1, m.getAllRecipients().length);
        assertEquals("Hello", m.getSubject());
        assertTrue(m.getContentType().toLowerCase().startsWith("text/plain"));
        assertTrue(m.getContentType().toLowerCase().contains("utf-8"));
        assertEquals("Code 123456", ((String) m.getContent()).trim());
    }

    @Test
    void nonAsciiSubjectAndBodyRoundTrip() throws Exception {
        String subject = "Lendex: आपका कोड ✓ café";
        String body = "Votre code est 123456 — merci ₹";
        assertTrue(transport().send("sender@example.com", "to@example.com", subject, body));
        MimeMessage m = parse(0);
        assertEquals(subject, m.getSubject());
        assertEquals(body, ((String) m.getContent()).trim());
        String raw = new String(Base64.getUrlDecoder().decode(new ObjectMapper().readTree(sendBodies.get(0)).get("raw").asText()), StandardCharsets.ISO_8859_1);
        assertTrue(raw.contains("Subject: =?UTF-8?"), "subject is RFC 2047 encoded");
    }

    @Test
    void oneTokenCallServesTwoSends() {
        GmailMailTransport t = transport();
        assertTrue(t.send("a@example.com", "b@example.com", "s1", "t1"));
        assertTrue(t.send("a@example.com", "b@example.com", "s2", "t2"));
        assertEquals(1, tokenCalls.get());
        assertEquals(2, sendCalls.get());
        assertEquals(authHeaders.get(0), authHeaders.get(1));
    }

    @Test
    void expiredTokenTriggersARefresh() {
        expiresIn = 30; // inside the 60 s safety margin, so it counts as expired at once
        GmailMailTransport t = transport();
        assertTrue(t.send("a@example.com", "b@example.com", "s1", "t1"));
        assertTrue(t.send("a@example.com", "b@example.com", "s2", "t2"));
        assertEquals(2, tokenCalls.get());
        assertEquals("Bearer fake-access-1", authHeaders.get(0));
        assertEquals("Bearer fake-access-2", authHeaders.get(1));
    }

    @Test
    void a401RefreshesOnceAndRetriesOnce() {
        rejectToken = "fake-access-1";
        assertTrue(transport().send("a@example.com", "b@example.com", "s", "t"));
        assertEquals(2, tokenCalls.get());
        assertEquals(2, sendCalls.get());
        assertEquals("Bearer fake-access-2", authHeaders.get(1));
    }

    @Test
    void aSecond401IsNotRetriedAgain() {
        sendStatus = 401;
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
        assertEquals(2, tokenCalls.get());
        assertEquals(2, sendCalls.get());
    }

    @Test
    void invalidGrantReturnsFalseAndSendsNothing() {
        tokenStatus = 400;
        tokenResponse = "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}";
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
        assertEquals(0, sendCalls.get());
    }

    @Test
    void tokenAnswerWithoutAccessTokenReturnsFalse() {
        tokenResponse = "{\"expires_in\":3600}";
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
        assertEquals(0, sendCalls.get());
    }

    @Test
    void serverErrorsReturnFalse() {
        for (int s : new int[] { 400, 403, 429, 500, 503 }) {
            sendStatus = s;
            assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"), "status " + s);
        }
    }

    @Test
    void connectionRefusedReturnsFalse() {
        server.stop(0);
        assertFalse(transport().send("a@example.com", "b@example.com", "s", "t"));
    }

    @Test
    void lineBreaksInHeaderValuesAreRejectedWithoutAnyCall() {
        GmailMailTransport t = transport();
        assertFalse(t.send("a@example.com", "b@example.com\r\nBcc: evil@example.com", "s", "t"));
        assertFalse(t.send("a@example.com", "b@example.com", "hi\r\nBcc: evil@example.com", "t"));
        assertFalse(t.send("a@example.com", "b@example.com", "hi\nBcc: evil@example.com", "t"));
        assertFalse(t.send("a@example.com\nBcc: evil@example.com", "b@example.com", "s", "t"));
        assertFalse(t.send("a@example.com", "b@example.com, c@example.com", "s", "t"));
        assertEquals(0, tokenCalls.get());
        assertEquals(0, sendCalls.get());
    }

    @Test
    void neverLogsSecretsTokensBodyOrFullRecipient(CapturedOutput out) {
        sendStatus = 500;
        assertFalse(transport().send("a@example.com", "victim.person@example.com", "Subj", "Secret body 654321"));
        tokenStatus = 400;
        tokenResponse = "{\"error\":\"invalid_grant\"}";
        assertFalse(transport().send("a@example.com", "victim.person@example.com", "Subj", "Secret body 654321"));
        String log = out.getAll();
        for (String bad : new String[] { CLIENT_SECRET, REFRESH, "fake-access-1", "654321", "victim.person@example.com" }) {
            assertFalse(log.contains(bad), "log leaked: " + bad);
        }
    }
}
