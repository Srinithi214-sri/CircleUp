package com.example.circleup.service;

import java.io.UnsupportedEncodingException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

//Writes and sends the invite email through the Gmail account in application.properties.
//Every email has a plain-text part and an HTML part, so it reads well in any mail app.
@Component
public class InviteMailer {

    private final JavaMailSender sender;
    private final String from;

    public InviteMailer(JavaMailSender sender, @Value("${spring.mail.username:}") String from) {
        this.sender = sender;
        this.from = from;
    }

    //False when no Gmail account is set (MAIL_USERNAME is empty)
    public boolean isConfigured() {
        return from != null && !from.isBlank();
    }

    //Throws MailException or MessagingException when the email cannot be sent
    public void sendInvite(String to, String inviterName, String groupName, String link)
            throws MessagingException, MailException {
        //Names are typed by people: no line breaks in the subject, and escaped inside the HTML
        String inviter = oneLine(inviterName);
        String group = oneLine(groupName);

        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        try {
            helper.setFrom(new InternetAddress(from, "CircleUp", "UTF-8"));
        } catch (UnsupportedEncodingException e) {
            throw new MessagingException("UTF-8 is not supported", e);
        }
        helper.setTo(to);
        helper.setSubject(inviter + " invited you to " + group + " on CircleUp");
        helper.setText(plainText(inviter, group, link, to), html(inviter, group, link, to));
        sender.send(message);
    }

    private static String plainText(String inviter, String group, String link, String to) {
        return inviter + " invited you to join " + group + " on CircleUp.\n\n"
                + "Join the circle: " + link + "\n\n"
                + "The link works once, only for the CircleUp account with this email address (" + to + "), "
                + "and expires in 7 days. If you don't have an account yet, create one with this address first.\n\n"
                + "Weren't expecting this? You can ignore this email.\n";
    }

    private static String html(String inviter, String group, String link, String to) {
        String safeInviter = HtmlUtils.htmlEscape(inviter);
        String safeGroup = HtmlUtils.htmlEscape(group);
        String safeLink = HtmlUtils.htmlEscape(link);
        String safeTo = HtmlUtils.htmlEscape(to);
        return """
                <!DOCTYPE html>
                <html><body style="margin:0;padding:24px;background:#fbf3f0;font-family:Arial,Helvetica,sans-serif;color:#1d2433">
                  <div style="max-width:480px;margin:0 auto;background:#ffffff;border-radius:16px;padding:32px">
                    <p style="margin:0 0 8px;font-size:14px;color:#014baa;font-weight:bold">CircleUp</p>
                    <h1 style="margin:0 0 16px;font-size:22px;line-height:1.3">%s invited you to join %s</h1>
                    <p style="margin:0 0 24px;font-size:15px;line-height:1.5">Share plans, split expenses and settle up with the people in this circle.</p>
                    <a href="%s" style="display:inline-block;background:#014baa;color:#ffffff;text-decoration:none;font-weight:bold;padding:12px 24px;border-radius:999px">Join %s</a>
                    <p style="margin:24px 0 0;font-size:13px;line-height:1.5;color:#5b6475">
                      The link works once, only for the CircleUp account with this email address (%s), and expires in 7 days.
                      If you don't have an account yet, create one with this address first.
                    </p>
                    <p style="margin:12px 0 0;font-size:13px;color:#5b6475">Weren't expecting this? You can ignore this email.</p>
                  </div>
                </body></html>
                """.formatted(safeInviter, safeGroup, safeLink, safeGroup, safeTo);
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("[\\r\\n]+", " ").strip();
    }
}
