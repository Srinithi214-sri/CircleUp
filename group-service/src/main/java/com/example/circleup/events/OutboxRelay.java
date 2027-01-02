package com.example.circleup.events;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

//Sends the messages in the outbox to Valkey, oldest first, twice a second. While Valkey is down they simply
//stay in the table, and go out in the right order once it is back.
//
//A message can be sent twice (if this service stops right after sending, before the row is deleted), but is
//never lost. Readers recognise a repeat by its messageId.
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private static final int BATCH = 200;
    //Any number will do, as long as nothing else in this database uses it
    private static final long LOCK = 7_301_001L;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final EventBus eventBus;

    private volatile boolean failing;

    public OutboxRelay(JdbcClient jdbc, JsonMapper json, EventBus eventBus) {
        this.jdbc = jdbc;
        this.json = json;
        this.eventBus = eventBus;
    }

    @Scheduled(initialDelayString = "${circleup.outbox.interval-ms}", fixedDelayString = "${circleup.outbox.interval-ms}")
    @Transactional
    public void sendWaiting() {
        //With several copies of this service, only one sends at a time: two would mix up the order.
        //Postgres gives the lock back by itself when the transaction ends.
        boolean ourTurn = jdbc.sql("select pg_try_advisory_xact_lock(?)").param(LOCK).query(Boolean.class).single();
        if (!ourTurn) {
            return;
        }

        List<Waiting> waiting = jdbc.sql("select id, stream, fields from outbox_events order by id limit " + BATCH)
                .query(Waiting.class).list();
        for (Waiting message : waiting) {
            try {
                eventBus.publish(message.stream(), json.readValue(message.fields(), new TypeReference<Map<String, String>>() {
                }));
            } catch (RuntimeException e) {
                //Stop here, so nothing overtakes this message. Logged once, not twice a second.
                if (!failing) {
                    log.error("Could not send group events to Valkey; they wait in outbox_events", e);
                }
                failing = true;
                return;
            }
            jdbc.sql("delete from outbox_events where id = ?").param(message.id()).update();
        }
        if (failing && !waiting.isEmpty()) {
            log.info("Valkey is back: sending the waiting group events");
            failing = false;
        }
    }

    record Waiting(long id, String stream, String fields) {
    }
}
