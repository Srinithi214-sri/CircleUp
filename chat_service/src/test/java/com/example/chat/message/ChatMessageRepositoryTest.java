package com.example.chat.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class ChatMessageRepositoryTest {
    @Autowired private ChatMessageRepository repository;
    @Autowired private DataSource dataSource;

    @Test
    void ordersByServerSequenceIdNotClientTimestampAndSupportsCursorPagination() {
        UUID group = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        UUID sender = UUID.randomUUID();
        Instant base = Instant.parse("2026-12-23T10:00:00Z");

        // Intentionally store skewed timestamps to confirm ordering uses server-generated id.
        ChatMessage m1 = repository.saveAndFlush(new ChatMessage(group, sender, "Alice", "first", base.plusSeconds(30)));
        ChatMessage m2 = repository.saveAndFlush(new ChatMessage(group, sender, "Bob", "second", base.minusSeconds(30)));
        repository.saveAndFlush(new ChatMessage(otherGroup, sender, "Eve", "other-group", base));
        ChatMessage m3 = repository.saveAndFlush(new ChatMessage(group, sender, "Alice", "third", base));

        assertThat(m1.getId()).isLessThan(m2.getId()).isLessThan(m3.getId());

        List<ChatMessage> afterM1 = repository.findByGroupIdAndIdGreaterThanOrderByIdAsc(
                group, m1.getId(), PageRequest.of(0, 10));
        assertThat(afterM1).extracting(ChatMessage::getContent).containsExactly("second", "third");

        List<ChatMessage> beforeM3 = repository.findByGroupIdAndIdLessThanOrderByIdDesc(
                group, m3.getId(), PageRequest.of(0, 10));
        assertThat(beforeM3).extracting(ChatMessage::getContent).containsExactly("second", "first");

        List<ChatMessage> latestTwo = repository.findByGroupIdOrderByIdDesc(group, PageRequest.of(0, 2));
        assertThat(latestTwo).extracting(ChatMessage::getContent).containsExactly("third", "second");
    }

    @Test
    void enforcesAtMostOnePollMessagePerEvent() {
        UUID group = UUID.randomUUID();
        UUID creator = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");

        repository.saveAndFlush(new ChatMessage(group, creator, "Alice", MessageType.EVENT_POLL, "Dinner", eventId, now));

        assertThatThrownBy(() -> repository.saveAndFlush(
                new ChatMessage(group, creator, "Alice", MessageType.EVENT_POLL, "Dinner retry", eventId, now)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void findsLatestMessagePerGroupInSingleQuery() {
        UUID group1 = UUID.randomUUID();
        UUID group2 = UUID.randomUUID();
        UUID emptyGroup = UUID.randomUUID();
        UUID sender = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");

        repository.saveAndFlush(new ChatMessage(group1, sender, "Alice", "old-1", now));
        repository.saveAndFlush(new ChatMessage(group1, sender, "Bob", "latest-1", now.plusSeconds(1)));
        repository.saveAndFlush(new ChatMessage(group2, sender, "Carol", "only-2", now.plusSeconds(2)));

        List<ChatMessage> latest = repository.findLatestByGroupIds(List.of(group1, group2, emptyGroup));
        assertThat(latest).extracting(ChatMessage::getContent).containsExactlyInAnyOrder("latest-1", "only-2");
    }

    @Test
    void chatMessagesTableUsesGeneratedBigintIdNotLegacyUuid() throws Exception {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT data_type, is_identity FROM information_schema.columns "
                             + "WHERE LOWER(table_name) = 'chat_messages' AND LOWER(column_name) = 'id'");
             ResultSet rs = statement.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("data_type").toUpperCase()).contains("BIGINT");
            assertThat(rs.getString("is_identity")).isEqualToIgnoringCase("YES");
        }
    }
}
