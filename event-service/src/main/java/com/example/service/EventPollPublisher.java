package com.example.service;

import com.example.service.ChatPollClient.EventPollPayload;
import com.example.service.ChatPollClient.EventPollUpdatePayload;
import io.grpc.StatusRuntimeException;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Publishes event polls and poll updates to chat-service strictly AFTER database commit
 * on a background thread with bounded retries, so a chat-service outage never blocks
 * or rolls back persisted events or RSVPs.
 */
@Component
public class EventPollPublisher {
    private static final Logger log = LoggerFactory.getLogger(EventPollPublisher.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_BACKOFF_MS = 250L;

    private final ChatPollClient chatPollClient;
    private final ExecutorService executor;

    @Autowired
    public EventPollPublisher(ChatPollClient chatPollClient, ExecutorService chatPollPublisherExecutor) {
        this.chatPollClient = chatPollClient;
        this.executor = chatPollPublisherExecutor;
    }

    public void publishCreatedAfterCommit(EventPollPayload payload) {
        afterCommit(() -> executor.submit(() -> executeWithRetry(
                "createEventPoll", payload.eventId(), () -> chatPollClient.createEventPoll(payload))));
    }

    public void publishUpdatedAfterCommit(EventPollUpdatePayload payload) {
        afterCommit(() -> executor.submit(() -> executeWithRetry(
                "notifyPollUpdated", payload.eventId(), () -> chatPollClient.notifyPollUpdated(payload))));
    }

    private void executeWithRetry(String operation, Object eventId, Runnable rpc) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                rpc.run();
                return;
            } catch (StatusRuntimeException exception) {
                log.warn("Chat poll sync {} failed for event {} (attempt {}/{}, status={})",
                        operation, eventId, attempt, MAX_ATTEMPTS, exception.getStatus().getCode());
            } catch (RuntimeException exception) {
                log.warn("Chat poll sync {} failed for event {} (attempt {}/{}): {}",
                        operation, eventId, attempt, MAX_ATTEMPTS, exception.getClass().getSimpleName());
            }
            if (attempt < MAX_ATTEMPTS) {
                try {
                    Thread.sleep(RETRY_BACKOFF_MS * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private static void afterCommit(Runnable task) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }
}
