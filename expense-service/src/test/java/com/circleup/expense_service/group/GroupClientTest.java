package com.circleup.expense_service.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;

class GroupClientTest {

    private static final String BASE_URL = "http://group-service.test";
    private static final String TOKEN = "header.payload.signature";

    private static final UUID GROUP_ID = UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
    private static final UUID OWNER_ID = UUID.fromString("1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a");
    private static final UUID ADMIN_ID = UUID.fromString("2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b");
    private static final UUID MEMBER_ID = UUID.fromString("3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c");
    private static final UUID STRANGER_ID = UUID.fromString("4fad7e96-5162-4a7f-8e3d-5c6b7a8f9e0d");

    private MockRestServiceServer server;
    private GroupClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GroupClient(builder.build());
    }

    // The shape group-service really returns for GET /groups/{id}, including fields we ignore
    private static String groupJson(UUID groupId) {
        return """
                {
                  "groupId": "%s",
                  "groupName": "Flat 4B",
                  "groupDescription": "Shared bills",
                  "groupOwnerId": "%s",
                  "memberCount": 3,
                  "members": [
                    {"userId": "%s", "name": "Olivia", "role": "OWNER", "joinedAt": "2026-01-02T10:00:00Z"},
                    {"userId": "%s", "name": "Adam", "role": "ADMIN", "joinedAt": "2026-01-03T10:00:00Z"},
                    {"userId": "%s", "name": "Mina", "role": "MEMBER", "joinedAt": "2026-01-04T10:00:00Z"}
                  ],
                  "createdAt": "2026-01-02"
                }
                """.formatted(groupId, OWNER_ID, OWNER_ID, ADMIN_ID, MEMBER_ID);
    }

    private static URI groupUri(UUID groupId) {
        return URI.create(BASE_URL + "/groups/" + groupId);
    }

    @Nested
    class GetGroup {

        @Test
        void forwardsTheCallersTokenAndReadsTheGroup() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andExpect(method(HttpMethod.GET))
                    .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                    .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                    .andRespond(withSuccess(groupJson(GROUP_ID), MediaType.APPLICATION_JSON));

            GroupView group = client.getGroup(GROUP_ID, TOKEN);

            server.verify();
            assertThat(group.groupId()).isEqualTo(GROUP_ID);
            assertThat(group.groupOwnerId()).isEqualTo(OWNER_ID);
            assertThat(group.members())
                    .extracting(GroupView.Member::userId, GroupView.Member::role, GroupView.Member::name)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple(OWNER_ID, "OWNER", "Olivia"),
                            org.assertj.core.groups.Tuple.tuple(ADMIN_ID, "ADMIN", "Adam"),
                            org.assertj.core.groups.Tuple.tuple(MEMBER_ID, "MEMBER", "Mina"));
            // Names are only for notification text; ids are matched whatever their case
            assertThat(group.nameOf(MEMBER_ID.toString().toUpperCase())).isEqualTo("Mina");
            assertThat(group.nameOf(java.util.UUID.randomUUID().toString())).isEmpty();
        }

        @Test
        void membershipAndOwnershipComeFromTheResponse() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withSuccess(groupJson(GROUP_ID), MediaType.APPLICATION_JSON));

            GroupView group = client.getGroup(GROUP_ID, TOKEN);

            assertThat(group.isMember(OWNER_ID)).isTrue();
            assertThat(group.isMember(ADMIN_ID)).isTrue();
            assertThat(group.isMember(MEMBER_ID)).isTrue();
            assertThat(group.isMember(STRANGER_ID)).isFalse();
            assertThat(group.isMember(null)).isFalse();

            assertThat(group.isOwner(OWNER_ID)).isTrue();
            // ADMIN is not treated as the owner
            assertThat(group.isOwner(ADMIN_ID)).isFalse();
            assertThat(group.isOwner(MEMBER_ID)).isFalse();
            assertThat(group.isOwner(null)).isFalse();

            assertThat(group.areAllMembers(List.of(OWNER_ID, MEMBER_ID))).isTrue();
            assertThat(group.areAllMembers(List.of(OWNER_ID, STRANGER_ID))).isFalse();
        }

        @Test
        void notFoundMeansTheGroupIsNotAccessible() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withStatus(HttpStatus.NOT_FOUND)
                            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                            .body("{\"status\":404,\"detail\":\"Group not found: " + GROUP_ID + "\"}"));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupNotAccessibleException.class)
                    .hasMessage("Group not found");
        }

        @ParameterizedTest
        @ValueSource(ints = {400, 401, 403, 409, 500, 502, 503, 504})
        void anyOtherErrorStatusFailsClosed(int status) {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withStatus(HttpStatus.valueOf(status)));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class)
                    .hasMessage("Group service unavailable");
        }

        @Test
        void connectionFailureFailsClosed() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withException(new IOException("Connection refused")));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @Test
        void timeoutFailsClosed() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withException(new SocketTimeoutException("Read timed out")));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @Test
        void unreadableBodyFailsClosed() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withSuccess("{not json", MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @Test
        void emptyBodyFailsClosed() {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withStatus(HttpStatus.OK));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "{\"groupId\":\"%1$s\",\"members\":[]}",
                "{\"groupId\":\"%1$s\",\"groupOwnerId\":\"%2$s\"}",
                "{\"groupId\":\"%1$s\",\"groupOwnerId\":\"%2$s\",\"members\":[{\"role\":\"MEMBER\"}]}",
                "{\"groupOwnerId\":\"%2$s\",\"members\":[]}"
        })
        void incompleteGroupFailsClosed(String template) {
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withSuccess(template.formatted(GROUP_ID, OWNER_ID), MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @Test
        void aDifferentGroupInTheAnswerFailsClosed() {
            UUID otherGroup = UUID.fromString("5abe8fa7-6273-4b80-9f4e-6d7c8b9a0f1e");
            server.expect(requestTo(groupUri(GROUP_ID)))
                    .andRespond(withSuccess(groupJson(otherGroup), MediaType.APPLICATION_JSON));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, TOKEN))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = "   ")
        void withoutATokenNothingIsSent(String token) {
            server.expect(never(), requestTo(groupUri(GROUP_ID)));

            assertThatThrownBy(() -> client.getGroup(GROUP_ID, token))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            server.verify();
        }
    }
}
