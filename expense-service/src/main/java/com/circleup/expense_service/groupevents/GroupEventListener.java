package com.circleup.expense_service.groupevents;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.SettlementService;

// Reads group-service's events from Valkey and decides, for this service only, what to do about them.
// What the messages look like is up to group-service (see its GroupEventPublisher).
// Same as notification-service's GroupEventListener, with our own consumer group.
@Component
public class GroupEventListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";

    // A consumer group: Valkey remembers which messages this service has already handled, so after a restart
    // it carries on where it stopped. The other services have their own groups and get every message too.
    public static final String CONSUMER_GROUP = "expense-service";

    private static final Logger log = LoggerFactory.getLogger(GroupEventListener.class);

    private final ExpenseService expenseService;
    private final SettlementService settlementService;
    private final StringRedisTemplate redis;

    public GroupEventListener(ExpenseService expenseService, SettlementService settlementService,
                              StringRedisTemplate redis) {
        this.expenseService = expenseService;
        this.settlementService = settlementService;
        this.redis = redis;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            if ("GROUP_DELETED".equals(fields.get("type"))) {
                // UUID.toString() gives the lowercase form, the same one GroupAccess makes clients use
                String groupId = UUID.fromString(fields.get("groupId")).toString();
                int expenses = expenseService.deleteForGroup(groupId);
                int settlements = settlementService.deleteForGroup(groupId);
                log.info("Group {} was deleted: removed {} expenses and {} settlements",
                        groupId, expenses, settlements);
            }
            // Any other type is not for this service, so it is skipped
        } catch (IllegalArgumentException | NullPointerException e) {
            // A broken message will not get better by trying again, so it is marked as handled below
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        }

        // "Done with this one". A message that is never acknowledged stays on Valkey's pending list.
        redis.opsForStream().acknowledge(CONSUMER_GROUP, message);
    }
}
