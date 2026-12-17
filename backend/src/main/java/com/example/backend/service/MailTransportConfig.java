package com.example.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/** Picks the email transport from MAIL_PROVIDER: smtp (default) or brevo. */
@Configuration
public class MailTransportConfig {

    @Bean
    public MailTransport mailTransport(JavaMailSender mailSender,
                                       @Value("${lendex.mail.provider:smtp}") String provider,
                                       @Value("${lendex.mail.brevo.api-key:}") String brevoKey,
                                       @Value("${lendex.mail.brevo.base-url:https://api.brevo.com}") String brevoBaseUrl) {
        String p = provider == null ? "smtp" : provider.trim().toLowerCase();
        switch (p) {
            case "", "smtp":
                return new SmtpMailTransport(mailSender);
            case "brevo":
                if (brevoKey == null || brevoKey.isBlank()) {
                    throw new IllegalStateException("MAIL_PROVIDER=brevo needs BREVO_API_KEY: create an API key in your Brevo account and set it.");
                }
                return new BrevoMailTransport(brevoKey, brevoBaseUrl);
            default:
                throw new IllegalStateException("MAIL_PROVIDER must be smtp or brevo, got: " + provider);
        }
    }
}
