package com.example.circleup.service;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

//Keeps invite emails from being used for spam: how many one person can send in 24 hours, and how many one
//address can get. Counted in its own table, because cancelling an invite deletes the invite itself.
@Component
class InviteEmailLimit {

    private static final String COUNT = "select count(*) from invite_emails where sent_at > now() - interval '1 day' and ";

    private final JdbcClient jdbc;
    private final int perSender;
    private final int perAddress;

    InviteEmailLimit(JdbcClient jdbc,
                     @Value("${circleup.invites.max-emails-per-sender}") int perSender,
                     @Value("${circleup.invites.max-emails-per-address}") int perAddress) {
        this.jdbc = jdbc;
        this.perSender = perSender;
        this.perAddress = perAddress;
    }

    //Counts one more email, or throws 429 when that would be too many
    void countOne(UUID senderId, String recipient) {
        //One at a time per sender and per address, or many requests at once could all pass the check.
        //Both locks end with the transaction, and everyone takes them in the same order.
        lock("invite-from:" + senderId);
        lock("invite-to:" + recipient);

        if (jdbc.sql(COUNT + "sender_id = ?").param(senderId).query(Integer.class).single() >= perSender) {
            throw tooMany("You've sent a lot of invite emails today. Try again tomorrow, or invite by phone.");
        }
        if (jdbc.sql(COUNT + "recipient = ?").param(recipient).query(Integer.class).single() >= perAddress) {
            throw tooMany("This address has already been sent several invites today. Try again tomorrow.");
        }
        jdbc.sql("insert into invite_emails (sender_id, recipient) values (?, ?)").params(senderId, recipient).update();
    }

    void forgetOld() {
        jdbc.sql("delete from invite_emails where sent_at < now() - interval '1 day'").update();
    }

    private void lock(String name) {
        jdbc.sql("select pg_advisory_xact_lock(hashtextextended(?, 0))").param(name).query((row, n) -> 1).list();
    }

    private static ResponseStatusException tooMany(String detail) {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, detail);
    }
}
