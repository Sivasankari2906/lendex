package com.example.backend.service;

/** One way of delivering a plain-text email. Implementations never log the message body. */
public interface MailTransport {

    /** @return true only if the mail server or API accepted the message. */
    boolean send(String from, String to, String subject, String text);
}
