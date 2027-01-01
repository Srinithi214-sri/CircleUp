package com.example.chat.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.chat.receipt.ChatGroupReadState;
import com.example.chat.receipt.ChatGroupReadStateId;
import com.example.chat.receipt.ChatGroupReadStateRepository;
import com.example.chat.report.MessageReport;
import com.example.chat.report.MessageReportRepository;
import com.example.chat.report.ReportReason;

/**
 * Verifies Flyway V1–V7 migrations, ddl-auto=validate, PostgreSQL full-text search (tsvector/GIN),
 * soft-delete exclusion, and unique constraints against real PostgreSQL when Docker is available.
 */
@DataJpaTest(properties = {
        "spring.flyway.enabled=true",
        "spring.flyway.baseline-on-migrate=true",
        "spring.flyway.baseline-version=0",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.sql.init.mode=never"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ChatPostgresIntegrationTest {
    private static final boolean DOCKER_AVAILABLE = isDockerAvailable();
    private static PostgreSQLContainer postgres;

    @BeforeAll
    static void requireDocker() {
        Assumptions.assumeTrue(DOCKER_AVAILABLE, "Docker daemon is not available");
    }

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        if (!DOCKER_AVAILABLE) {
            registry.add("spring.datasource.url",
                    () -> "jdbc:h2:mem:chat-pg-skip;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
            registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
            registry.add("spring.flyway.enabled", () -> "false");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
            return;
        }
        postgres = new PostgreSQLContainer("postgres:16-alpine");
        postgres.start();
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired private ChatMessageRepository messageRepository;
    @Autowired private MessageReportRepository reportRepository;
    @Autowired private ChatGroupReadStateRepository readStateRepository;

    @Test
    void readWatermarksOnlyMoveForward() {
        Assumptions.assumeTrue(DOCKER_AVAILABLE, "Docker daemon is not available");
        UUID group = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-29T12:00:00Z");

        assertThat(readStateRepository.advance(group, user, 5, 0, now)).isEqualTo(1);
        assertThat(readStateRepository.findById(new ChatGroupReadStateId(group, user)).orElseThrow().getReadAt()).isNull();
        assertThat(readStateRepository.advance(group, user, 10, 10, now.plusSeconds(1))).isEqualTo(1);
        // A late "delivered" must not undo the read
        assertThat(readStateRepository.advance(group, user, 7, 0, now.plusSeconds(2))).isZero();
        assertThat(readStateRepository.advance(group, user, 12, 0, now.plusSeconds(3))).isEqualTo(1);

        ChatGroupReadState state = readStateRepository.findById(new ChatGroupReadStateId(group, user)).orElseThrow();
        assertThat(state.getLastReadMessageId()).isEqualTo(10);
        assertThat(state.getReadAt()).isEqualTo(now.plusSeconds(1));
        assertThat(state.getLastDeliveredMessageId()).isEqualTo(12);
        assertThat(state.getDeliveredAt()).isEqualTo(now.plusSeconds(3));
    }

    @Test
    void fullTextSearchFindsMatchingActiveMessagesAndExcludesDeletedAndOtherGroups() {
        Assumptions.assumeTrue(DOCKER_AVAILABLE, "Docker daemon is not available");
        UUID groupA = UUID.randomUUID();
        UUID groupB = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-29T12:00:00Z");

        ChatMessage match = messageRepository.saveAndFlush(new ChatMessage(
                groupA, alice, "Alice", "Let us book the cricket stadium tomorrow", now));
        ChatMessage deleted = new ChatMessage(
                groupA, alice, "Alice", "Hidden cricket password", now.plusSeconds(1));
        deleted.softDelete(alice, now.plusSeconds(2));
        messageRepository.saveAndFlush(deleted);
        messageRepository.saveAndFlush(new ChatMessage(
                groupB, alice, "Alice", "Other group cricket match", now.plusSeconds(3)));

        List<ChatMessage> hits = messageRepository.searchInGroups(List.of(groupA), "cricket", 20, 0);
        assertThat(hits).extracting(ChatMessage::getId).containsExactly(match.getId());
    }

    @Test
    void enforcesUniqueReportPerMessageAndReporter() {
        Assumptions.assumeTrue(DOCKER_AVAILABLE, "Docker daemon is not available");
        UUID group = UUID.randomUUID();
        UUID reporter = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-29T12:00:00Z");
        ChatMessage message = messageRepository.saveAndFlush(new ChatMessage(
                group, UUID.randomUUID(), "Alice", "spam link", now));

        reportRepository.saveAndFlush(new MessageReport(
                message.getId(), group, reporter, ReportReason.SPAM, "spam", now));

        assertThatThrownBy(() -> reportRepository.saveAndFlush(new MessageReport(
                message.getId(), group, reporter, ReportReason.HARASSMENT, "dup", now)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }
}
