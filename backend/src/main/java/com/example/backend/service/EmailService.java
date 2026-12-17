package com.example.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    private final MailTransport transport;
    private final String fromAddress;

    public EmailService(MailTransport transport,
                        @Value("${lendex.mail.from:lendex.team@gmail.com}") String fromAddress) {
        this.transport = transport;
        this.fromAddress = fromAddress;
    }

    /** @return false if the message could not be handed to the mail server or API. */
    public boolean sendEmail(String toEmail, String subject, String message) {
        return transport.send(fromAddress, toEmail, subject, message);
    }

    /** @return false if the message could not be handed to the mail server or API. */
    public boolean sendEmailFromLendex(String toEmail, String subject, String message) {
        return transport.send(fromAddress, toEmail, subject, message);
    }
}
