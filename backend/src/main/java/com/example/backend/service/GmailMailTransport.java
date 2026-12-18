package com.example.backend.service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;

import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * Sends through the Gmail API over HTTPS (port 443): a refresh token is exchanged for a short-lived access
 * token, which is cached until about 60 seconds before it expires. Never logs tokens, secrets, message
 * bodies or full recipient addresses.
 */
public class GmailMailTransport implements MailTransport {

    private static final Logger log = LoggerFactory.getLogger(GmailMailTransport.class);
    private static final long REFRESH_MARGIN_MS = 60_000L;
    private static final long DEFAULT_EXPIRES_IN_S = 3600L;

    private final String clientId;
    private final String clientSecret;
    private final String refreshToken;
    private final String tokenUrl;
    private final RestClient http;
    private final String apiBase;

    private String accessToken;
    private long accessTokenExpiresAtMs;

    public GmailMailTransport(String clientId, String clientSecret, String refreshToken, String tokenUrl, String apiBase) {
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.refreshToken = refreshToken == null ? "" : refreshToken.trim();
        this.tokenUrl = tokenUrl == null || tokenUrl.isBlank() ? "https://oauth2.googleapis.com/token" : tokenUrl.trim();
        this.apiBase = apiBase == null || apiBase.isBlank() ? "https://gmail.googleapis.com" : apiBase.trim();
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean send(String from, String to, String subject, String text) {
        String raw;
        try {
            raw = buildRaw(from, to, subject, text);
        } catch (Exception e) {
            log.error("Gmail email rejected before sending: {}", e.getClass().getSimpleName());
            return false;
        }
        try {
            String token = accessToken(null);
            int status = post(token, raw);
            if (status == 401) {
                token = accessToken(token);
                status = post(token, raw);
            }
            if (status != 200) {
                log.error("Gmail API answered HTTP {}", status);
                return false;
            }
            return true;
        } catch (Exception e) {
            log.error("Gmail email failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    static String buildRaw(String from, String to, String subject, String text) throws Exception {
        if (hasLineBreak(from) || hasLineBreak(to) || hasLineBreak(subject)) {
            throw new IllegalArgumentException("line break in header value");
        }
        MimeMessage m = new MimeMessage(Session.getInstance(new Properties()));
        m.setFrom(new InternetAddress(from, "Lendex", "UTF-8"));
        m.setRecipient(jakarta.mail.Message.RecipientType.TO, new InternetAddress(to, true));
        m.setSubject(subject, "UTF-8");
        m.setText(text, "UTF-8");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.writeTo(out);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray());
    }

    private static boolean hasLineBreak(String s) {
        return s == null || s.indexOf('\r') >= 0 || s.indexOf('\n') >= 0;
    }

    private int post(String token, String raw) {
        try {
            http.post().uri(apiBase + "/gmail/v1/users/me/messages/send")
                    .header("Authorization", "Bearer " + token)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("raw", raw))
                    .retrieve()
                    .toBodilessEntity();
            return 200;
        } catch (RestClientResponseException e) {
            return e.getStatusCode().value();
        }
    }

    /** Returns a valid token; fetches a new one if none is cached, it is near expiry, or it is the one that was rejected. */
    private synchronized String accessToken(String rejected) {
        long now = System.currentTimeMillis();
        if (accessToken != null && now < accessTokenExpiresAtMs - REFRESH_MARGIN_MS && !accessToken.equals(rejected)) {
            return accessToken;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("refresh_token", refreshToken);
        form.add("grant_type", "refresh_token");
        JsonNode j = http.post().uri(tokenUrl)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .accept(MediaType.APPLICATION_JSON)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        String token = j == null ? "" : j.path("access_token").asText("");
        if (token.isBlank()) {
            throw new IllegalStateException("token response has no access_token");
        }
        long expiresIn = j.path("expires_in").asLong(DEFAULT_EXPIRES_IN_S);
        accessToken = token;
        accessTokenExpiresAtMs = now + expiresIn * 1000L;
        return token;
    }
}
