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

import com.example.chat.receipt.ChatGroupReadState;
import com.example.chat.receipt.ChatGroupReadStateRepository;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false"
})
class ChatMessageRepositoryTest {
    @Autowired private ChatMessageRepository repository;
    @Autowired private ChatGroupReadStateRepository readStateRepository;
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
    void countsUnreadMessagesPerGroupInSingleQueryExcludingOwnAndDeleted() {
        UUID group1 = UUID.randomUUID();
        UUID group2 = UUID.randomUUID();
        UUID emptyGroup = UUID.randomUUID();
        UUID me = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-23T10:00:00Z");

        ChatMessage g1Read = repository.saveAndFlush(new ChatMessage(group1, other, "Bob", "already read", now));
        repository.saveAndFlush(new ChatMessage(group1, me, "Me", "my own message", now.plusSeconds(1)));
        ChatMessage g1Deleted = new ChatMessage(group1, other, "Bob", "deleted", now.plusSeconds(2));
        g1Deleted.softDelete(other, now.plusSeconds(3));
        repository.saveAndFlush(g1Deleted);
        repository.saveAndFlush(new ChatMessage(group1, other, "Bob", "unread 1", now.plusSeconds(4)));
        repository.saveAndFlush(new ChatMessage(group1, other, "Bob", "unread 2", now.plusSeconds(5)));

        // Group 2 has NO read-state row yet: both messages from other are unread (SYSTEM excluded).
        repository.saveAndFlush(new ChatMessage(group2, other, "Bob", MessageType.SYSTEM, "Bob joined the circle", null, now.minusSeconds(1)));
        repository.saveAndFlush(new ChatMessage(group2, other, "Bob", "g2 unread 1", now));
        repository.saveAndFlush(new ChatMessage(group2, me, "Me", "g2 mine", now.plusSeconds(1)));

        ChatGroupReadState state = new ChatGroupReadState(group1, me);
        state.advanceRead(g1Read.getId(), now.plusSeconds(1));
        readStateRepository.saveAndFlush(state);

        List<ChatMessageRepository.UnreadGroupCount> counts =
                repository.countUnreadByGroupIds(me, List.of(group1, group2, emptyGroup));
        assertThat(counts).hasSize(2);
        assertThat(counts.stream().filter(c -> c.getGroupId().equals(group1)).findFirst().orElseThrow().getUnreadCount())
                .isEqualTo(2L);
        assertThat(counts.stream().filter(c -> c.getGroupId().equals(group2)).findFirst().orElseThrow().getUnreadCount())
                .isEqualTo(1L);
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
