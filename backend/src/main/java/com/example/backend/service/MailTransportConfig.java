package com.example.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/** Picks the email transport from MAIL_PROVIDER: smtp (default), brevo or gmail (Gmail API over HTTPS). */
@Configuration
public class MailTransportConfig {

    @Bean
    public MailTransport mailTransport(JavaMailSender mailSender,
                                       @Value("${lendex.mail.provider:smtp}") String provider,
                                       @Value("${lendex.mail.brevo.api-key:}") String brevoKey,
                                       @Value("${lendex.mail.brevo.base-url:https://api.brevo.com}") String brevoBaseUrl,
                                       @Value("${lendex.mail.gmail.client-id:}") String gmailClientId,
                                       @Value("${lendex.mail.gmail.client-secret:}") String gmailClientSecret,
                                       @Value("${lendex.mail.gmail.refresh-token:}") String gmailRefreshToken,
                                       @Value("${lendex.mail.gmail.token-url:https://oauth2.googleapis.com/token}") String gmailTokenUrl,
                                       @Value("${lendex.mail.gmail.api-base:https://gmail.googleapis.com}") String gmailApiBase,
                                       @Value("${lendex.mail.from:}") String from) {
        String p = provider == null ? "smtp" : provider.trim().toLowerCase();
        switch (p) {
            case "", "smtp":
                return new SmtpMailTransport(mailSender);
            case "brevo":
                if (brevoKey == null || brevoKey.isBlank()) {
                    throw new IllegalStateException("MAIL_PROVIDER=brevo needs BREVO_API_KEY: create an API key in your Brevo account and set it.");
                }
                return new BrevoMailTransport(brevoKey, brevoBaseUrl);
            case "gmail": {
                java.util.List<String> missing = new java.util.ArrayList<>();
                if (isBlank(gmailClientId)) missing.add("GMAIL_CLIENT_ID");
                if (isBlank(gmailClientSecret)) missing.add("GMAIL_CLIENT_SECRET");
                if (isBlank(gmailRefreshToken)) missing.add("GMAIL_REFRESH_TOKEN");
                if (isBlank(from)) missing.add("MAIL_FROM");
                if (!missing.isEmpty()) {
                    throw new IllegalStateException("MAIL_PROVIDER=gmail needs " + String.join(", ", missing)
                            + ": see \"Send email with your own Gmail\" in README.md.");
                }
                return new GmailMailTransport(gmailClientId, gmailClientSecret, gmailRefreshToken, gmailTokenUrl, gmailApiBase);
            }
            default:
                throw new IllegalStateException("MAIL_PROVIDER must be smtp, brevo or gmail, got: " + provider);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
