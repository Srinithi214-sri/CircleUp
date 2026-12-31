# Required Changes in Sibling Services

Only `chat_service/` was mounted/writable in the workspace, so the exact changes for the other services (against git `HEAD` `1b4c1ea`) are captured here. **`notification-service` requires no changes** (its `GroupEventListener` already skips unknown event types on `circleup:group-events`).

---

## 1. `postgres/init/01-create-databases.sql`

Add `chats_db`:

```sql
CREATE DATABASE groups_db;
CREATE DATABASE expenses_db;
CREATE DATABASE notify_db;
CREATE DATABASE events_db;
CREATE DATABASE chats_db;
```

*(If your Postgres volume already exists, run once: `CREATE DATABASE chats_db;`)*

---

## 2. `docker-compose.yml`

Add `chat-service` and update `event-service` environment variables:

```yaml
  event-service:
    environment:
      # ...existing env vars...
      CHAT_SERVICE_GRPC_TARGET: static://chat-service:9092
      INTERNAL_GRPC_TOKEN: ${INTERNAL_GRPC_TOKEN:-circleup-dev-internal-token}

  chat-service:
    build: ./chat_service
    environment:
      CHAT_DATABASE_URL: jdbc:postgresql://postgres:5432/chats_db
      DB_USERNAME: circleup
      DB_PASSWORD: ${DB_PASSWORD}
      SPRING_DATA_REDIS_HOST: valkey
      JWT_PUBLIC_KEY_PATH: /run/secrets/jwt_public_key
      EUREKA_CLIENT_SERVICEURL_DEFAULTZONE: http://eureka-server:8761/eureka/
      GROUP_SERVICE_GRPC_HOST: group-service
      GROUP_SERVICE_GRPC_PORT: 9090
      EVENT_SERVICE_GRPC_HOST: event-service
      EVENT_SERVICE_GRPC_PORT: 9093
      CHAT_SERVICE_GRPC_PORT: 9092
      INTERNAL_GRPC_TOKEN: ${INTERNAL_GRPC_TOKEN:-circleup-dev-internal-token}
    secrets:
      - jwt_public_key
    ports:
      - "8085:8084"
    depends_on:
      postgres:
        condition: service_healthy
      eureka-server:
        condition: service_started
      valkey:
        condition: service_started
      group-service:
        condition: service_started
    networks:
      - circleup-network
    restart: unless-stopped
```

---

## 3. `api-gateway/apisix.yaml`

Add chat REST routes (protected by `logged-in`) and the `/ws` WebSocket route (**without** `logged-in`, because browser WebSocket APIs cannot send `Authorization` headers on upgrade; JWT is validated on STOMP `CONNECT` by `StompAuthenticationInterceptor`):

```yaml
  - id: chat-service-rest
    uris:
      - /groups/*/messages
      - /groups/*/polls/*
    plugin_config_id: logged-in
    upstream:
      service_name: CHAT-SERVICE
      discovery_type: eureka
      type: roundrobin

  - id: chat-service-ws
    uris:
      - /ws
    enable_websocket: true
    upstream:
      service_name: CHAT-SERVICE
      discovery_type: eureka
      type: roundrobin
```

*(Also note `cors.allow_origins` in `global_rules`: add `http://localhost:8085,http://localhost:8000` if serving the HTML test client from those origins.)*

---

## 4. `authentication-service/src/main/java/com/example/security/JwtUtil.java`

Fixes the broken merge conflict in `HEAD` (extra `}` and undefined `token` / `CustomUserDetails`) and ensures both `userId` and `name` claims are emitted in every JWT:

```java
    public String generateToken(UserDetails userDetails) {
        JwtBuilder token = Jwts.builder()
                .subject(userDetails.getUsername())
                .claim("role", userDetails.getAuthorities().stream()
                        .findFirst()
                        .orElseThrow()
                        .getAuthority()
                        .replaceFirst("^ROLE_", ""))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(privateKey, Jwts.SIG.RS256);

        if (userDetails instanceof CustomerUserDetails customerUserDetails) {
            token.claim("userId", customerUserDetails.getId().toString());
            token.claim("name", customerUserDetails.getFullName());
        }
        return token.compact();
    }
```

---

## 5. `group-service` (backward-compatible)

1. **`src/main/proto/group.proto`** — keep `user_ids = 1` intact; add `MemberInfo` and `members = 2`:
   ```protobuf
   message MemberInfo {
     string user_id = 1;
     string display_name = 2;
   }

   message GetMembersReply {
     repeated string user_ids = 1;
     repeated MemberInfo members = 2;
   }
   ```
2. **`GroupMembershipEndpoint.java`** — populate both `user_ids` and `members` from `group.getMembers()`.
3. **`events/GroupMemberChangedEvent.java`** (new record):
   ```java
   package com.example.circleup.events;

   import java.util.UUID;

   public record GroupMemberChangedEvent(UUID groupId, UUID userId, String type) { }
   ```
4. **`events/GroupEventPublisher.java`** — add `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`:
   ```java
   @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
   public void memberChanged(GroupMemberChangedEvent event) {
       eventBus.publish(STREAM, Map.of(
               "type", event.type(),
               "groupId", event.groupId().toString(),
               "userId", event.userId().toString()));
   }
   ```
5. **`service/GroupService.java`**:
   - At end of `joinGroup(...)`: `events.publishEvent(new GroupMemberChangedEvent(group.getGroupId(), userId, "MEMBER_ADDED"));`
   - At end of `removeMember(...)`: `events.publishEvent(new GroupMemberChangedEvent(groupId, memberId, "MEMBER_REMOVED"));`

---

## 6. `event-service`

1. **`pom.xml`** — add `org.springframework.boot:spring-boot-starter-grpc-server`.
2. **`EventServiceApplication.java`** — add `@EnableScheduling` for the outbox retry worker.
3. **`application.properties`**:
   ```properties
   spring.grpc.server.port=${EVENT_SERVICE_GRPC_PORT:9093}
   spring.grpc.client.channel.chats.target=${CHAT_SERVICE_GRPC_TARGET:static://localhost:9092}
   event.grpc.internal-token=${INTERNAL_GRPC_TOKEN:circleup-dev-internal-token}
   event.outbox.poll-interval-ms=5000
   ```
4. **Copy `chat_service/src/main/proto/chat.proto` and `event.proto`** into `event-service/src/main/proto/`.
5. **Transactional Outbox (`event_outbox` table in `events_db`)**:
   - Entity `EventOutbox`: `id` (`BIGSERIAL`), `eventId` (`UUID`), `groupId` (`UUID`), `taskType` (`POLL_CREATE` | `POLL_UPDATED`), `payload` (`TEXT` JSON), `status` (`PENDING` | `DONE`), `attempts`, `nextAttemptAt`, `createdAt`.
   - When `EventService.createEvent` commits, save an `event_outbox` row (`POLL_CREATE`, initial counts `YES=1, NO=0, MAYBE=0`). Event creation **always succeeds** even if `chat-service` is down.
   - When `EventRSVPService.submit` commits (or `updateEvent`/`deleteEvent`), save an `event_outbox` row (`POLL_UPDATED`).
   - `EventOutboxWorker` (`@Scheduled(fixedDelayString = "${event.outbox.poll-interval-ms:5000}")`) fetches pending rows where `nextAttemptAt <= now`, calls `ChatPollServiceBlockingStub` with `x-internal-token` header:
     - On success: mark `DONE`.
     - On failure: increment `attempts` and set `nextAttemptAt = now + min(60s, 2^attempts seconds)`. Because `CreateEventPoll` is idempotent on `event_id`, retries never create duplicate polls.
6. **gRPC server `EventPollGrpcEndpoint`** (`@GrpcService` extending `EventPollServiceGrpc.EventPollServiceImplBase`):
   - `submitVote`: delegates to `EventRSVPService.submit(eventId, status)` (Spring Boot verifies the forwarded Bearer JWT and `event-service` checks membership & cancellation). Returns updated `EventPollSummary` (counts + caller's `my_vote`).
   - `getPollSummaries`: verifies caller is a member of each event's group, returns batch counts + caller's `my_vote` (used by `chat-service` when rendering chat history).
   - `getEventPollDetails`: single-event equivalent.
7. **Note on `EventRSVPService.getPoll(eventId)`**: compute `counts` directly from the `responses` list loaded from PostgreSQL (or only read counts from cache when not already querying all rows) so counts and lists can never disagree.
8. **Note on `GrpcClientConfiguration`**: only attach `BearerTokenAuthenticationInterceptor` to the `groups` client (`@ImportGrpcClients` / channel-scoped interceptor), NOT as a global interceptor, so `chats` calls use `x-internal-token` cleanly even from the scheduled outbox worker where no user JWT exists!
