package com.example.backend.service;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class MailTransportConfigTest {

    final MailTransportConfig cfg = new MailTransportConfig();
    final JavaMailSenderImpl smtp = new JavaMailSenderImpl();

    @Test
    void smtpIsTheDefault() {
        assertInstanceOf(SmtpMailTransport.class, cfg.mailTransport(smtp, "smtp", "", "https://x", "", "", "", "", "", ""));
        assertInstanceOf(SmtpMailTransport.class, cfg.mailTransport(smtp, "", "", "https://x", "", "", "", "", "", ""));
    }

    @Test
    void brevoWithAKeyUsesTheApi() {
        assertInstanceOf(BrevoMailTransport.class, cfg.mailTransport(smtp, "brevo", "k", "https://x", "", "", "", "", "", ""));
    }

    @Test
    void brevoWithoutAKeyFailsAtStartupNamingTheVariable() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> cfg.mailTransport(smtp, "brevo", " ", "https://x", "", "", "", "", "", ""));
        assertTrue(e.getMessage().contains("BREVO_API_KEY"));
    }

    @Test
    void unknownProviderFails() {
        assertThrows(IllegalStateException.class, () -> cfg.mailTransport(smtp, "pigeon", "", "https://x", "", "", "", "", "", ""));
    }

    private MailTransport gmail(String id, String secret, String token, String from) {
        return cfg.mailTransport(smtp, "gmail", "", "https://x", id, secret, token, "https://t", "https://g", from);
    }

    @Test
    void gmailWithAllValuesUsesTheGmailApi() {
        assertInstanceOf(GmailMailTransport.class, gmail("id", "sec", "rt", "me@example.com"));
    }

    @Test
    void gmailFailsAtStartupNamingEachMissingVariable() {
        String[][] cases = {
            { "", "sec", "rt", "me@example.com", "GMAIL_CLIENT_ID" },
            { "id", " ", "rt", "me@example.com", "GMAIL_CLIENT_SECRET" },
            { "id", "sec", "", "me@example.com", "GMAIL_REFRESH_TOKEN" },
            { "id", "sec", "rt", "", "MAIL_FROM" },
        };
        for (String[] c : cases) {
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> gmail(c[0], c[1], c[2], c[3]));
            assertTrue(e.getMessage().contains(c[4]), e.getMessage());
        }
        IllegalStateException all = assertThrows(IllegalStateException.class, () -> gmail("", "", "", ""));
        for (String n : new String[] { "GMAIL_CLIENT_ID", "GMAIL_CLIENT_SECRET", "GMAIL_REFRESH_TOKEN", "MAIL_FROM" }) {
            assertTrue(all.getMessage().contains(n));
        }
    }
}
