package com.example.backend.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class MailTransportConfigTest {

    final MailTransportConfig cfg = new MailTransportConfig();
    final JavaMailSenderImpl smtp = new JavaMailSenderImpl();

    @Test
    void smtpIsTheDefault() {
        assertInstanceOf(SmtpMailTransport.class, cfg.mailTransport(smtp, "smtp", "", "https://x"));
        assertInstanceOf(SmtpMailTransport.class, cfg.mailTransport(smtp, "", "", "https://x"));
    }

    @Test
    void brevoWithAKeyUsesTheApi() {
        assertInstanceOf(BrevoMailTransport.class, cfg.mailTransport(smtp, "brevo", "k", "https://x"));
    }

    @Test
    void brevoWithoutAKeyFailsAtStartupNamingTheVariable() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> cfg.mailTransport(smtp, "brevo", " ", "https://x"));
        assertTrue(e.getMessage().contains("BREVO_API_KEY"));
    }

    @Test
    void unknownProviderFails() {
        assertThrows(IllegalStateException.class, () -> cfg.mailTransport(smtp, "pigeon", "", "https://x"));
    }
}
