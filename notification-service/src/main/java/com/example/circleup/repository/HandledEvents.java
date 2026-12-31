package com.example.circleup.repository;

import java.time.Instant;
import java.time.ZoneOffset;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

//The handled_events table: which group events have been dealt with
@Repository
public class HandledEvents {

    private final JdbcClient jdbc;

    public HandledEvents(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    //False when the event is already in the table. If two copies try the same event at the same moment,
    //the second waits here until the first is done.
    public boolean addIfNew(String key) {
        return jdbc.sql("insert into handled_events (event_key) values (?) on conflict do nothing")
                .param(key).update() == 1;
    }

    public int deleteBefore(Instant before) {
        return jdbc.sql("delete from handled_events where handled_at < ?")
                .param(before.atOffset(ZoneOffset.UTC)).update();
    }
}
