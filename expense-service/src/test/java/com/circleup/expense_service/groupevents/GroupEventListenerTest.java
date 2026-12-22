package com.circleup.expense_service.groupevents;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.Record;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.circleup.expense_service.service.ExpenseService;
import com.circleup.expense_service.service.SettlementService;

// Hands the listener messages directly, as Valkey would. ExpenseRepositoryTest checks the deletes themselves.
class GroupEventListenerTest {

    private final ExpenseService expenseService = mock(ExpenseService.class);
    private final SettlementService settlementService = mock(SettlementService.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
    private final GroupEventListener listener = new GroupEventListener(expenseService, settlementService, redis);

    @Test
    void deletesTheExpensesAndSettlementsOfADeletedGroup() {
        String groupId = UUID.randomUUID().toString();

        listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", groupId)));

        verify(expenseService).deleteForGroup(groupId);
        verify(settlementService).deleteForGroup(groupId);
    }

    @Test
    void skipsOtherTypesAndBrokenMessagesButMarksThemAllAsHandled() {
        listener.onMessage(event(Map.of("type", "GROUP_RENAMED", "groupId", UUID.randomUUID().toString())));
        listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", "not-a-uuid")));
        listener.onMessage(event(Map.of("type", "GROUP_DELETED")));

        verifyNoMoreInteractions(expenseService, settlementService);
        // None of them is left stuck on Valkey's pending list
        verify(redis.opsForStream(), times(3)).acknowledge(eq(GroupEventListener.CONSUMER_GROUP), any(Record.class));
    }

    private static MapRecord<String, String, String> event(Map<String, String> fields) {
        return StreamRecords.string(fields).withStreamKey(GroupEventListener.STREAM);
    }
}
