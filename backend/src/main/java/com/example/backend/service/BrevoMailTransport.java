package com.example.backend.service;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Sends through Brevo's transactional email API over HTTPS (port 443), which free hosts allow.
 * The sender address must be verified in the Brevo account. Never logs the API key or the message.
 */
public class BrevoMailTransport implements MailTransport {

    private static final Logger log = LoggerFactory.getLogger(BrevoMailTransport.class);

    private final String apiKey;
    private final RestClient http;

    public BrevoMailTransport(String apiKey, String baseUrl) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        org.springframework.http.client.SimpleClientHttpRequestFactory factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(10_000);
        String base = baseUrl == null || baseUrl.isBlank() ? "https://api.brevo.com" : baseUrl.trim();
        this.http = RestClient.builder().baseUrl(base).requestFactory(factory).build();
    }

    @Override
    public boolean send(String from, String to, String subject, String text) {
        Map<String, Object> body = Map.of(
                "sender", Map.of("name", "Lendex", "email", from),
                "to", List.of(Map.of("email", to)),
                "subject", subject,
                "textContent", text);
        try {
            http.post().uri("/v3/smtp/email")
                    .header("api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            log.error("Brevo email failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
