package com.circleup.expense_service.service;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Tells the other services about expenses through the shared Valkey stream circleup:group-events,
 * as group-service, call-service and event-service do. A stream keeps the message until each
 * service's consumer group has read it, so chat-service catches up after being down.
 * Services that do not know a message's type skip it.
 */
@Component
public class ExpenseEvents {

    static final String STREAM = "circleup:group-events";

    private static final Logger log = LoggerFactory.getLogger(ExpenseEvents.class);

    // Keep about the newest 10,000 messages, so Valkey does not fill up
    private static final XAddOptions KEEP_NEWEST = XAddOptions.maxlen(10_000).approximateTrimming(true);

    private final StringRedisTemplate redis;

    public ExpenseEvents(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Call only after the delete is committed. chat-service marks the expense's chat card as deleted. Never throws. */
    public void expenseDeleted(String groupId, String expenseId) {
        Map<String, String> fields = Map.of("type", "EXPENSE_DELETED", "groupId", groupId, "expenseId", expenseId);
        try {
            redis.opsForStream().add(StreamRecords.string(fields).withStreamKey(STREAM), KEEP_NEWEST);
        } catch (RuntimeException e) {
            // The expense is already deleted, so the request must not fail; the chat card keeps its details
            log.error("Could not publish EXPENSE_DELETED for expense {} to {}", expenseId, STREAM, e);
        }
    }
}
