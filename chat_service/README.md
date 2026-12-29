# CircleUp Chat Service

WhatsApp-like group chat microservice for CircleUp. Stores group messages and event poll metadata in PostgreSQL (`chats_db`), checks membership via `group-service` gRPC, keeps `event-service` as the source of truth for `EventRsvp` votes, caches hot reads in Valkey (fail-open), and broadcasts messages and poll updates in real time over WebSocket + STOMP.

## REST, WebSocket, and gRPC Contract

### REST (JWT required + group membership check)
- `GET /groups/{groupId}/messages?afterId=&beforeId=&limit=50`
  - Ordered **oldest-first** by server-generated monotonic sequence ID (`chat_messages.id`).
  - No cursor: latest `limit` messages (served from Valkey recent cache when populated).
  - `afterId`: missed messages with `id > afterId` (reconnect catch-up, no gaps/duplicates).
  - `beforeId`: older messages with `id < beforeId` (scroll back).
  - Poll messages include live `counts` and the calling user's `myVote`.
- `PUT /groups/{groupId}/polls/{eventId}/vote`
  - Body: `{ "vote": "YES" | "NO" | "MAYBE" }`
  - Delegates vote storage to `event-service` over gRPC (forwarding user JWT), updates cache, broadcasts `POLL_UPDATED`.

### WebSocket / STOMP (`/ws`)
- `CONNECT`: header `Authorization: Bearer <JWT>` (validated with RS256 public key; extracts `userId` and `name`).
- `SUBSCRIBE /topic/groups/{groupId}`: checks group membership via `group-service` (cached in Valkey). Removed members are disconnected (`1008`) when `MEMBER_REMOVED` arrives on `circleup:group-events`.
- `SUBSCRIBE /user/queue/errors`: per-user STOMP validation/error feedback.
- `SEND /app/groups/{groupId}/chat.send`: `{ "content": "Hello!" }` (no `senderId` accepted). Saved to PostgreSQL before broadcast.
- `SEND /app/groups/{groupId}/polls/{eventId}/vote`: `{ "vote": "YES" | "NO" | "MAYBE" }`.
- `SEND /app/presence`: `{ "visible": false }` when the browser tab goes to the background, `true` when it is back (assumed after connecting). Members with the chat open only in hidden tabs still get messages live, and are notified too.
- Server broadcasts either a `MessageResponse` (`TEXT` or `EVENT_POLL`) or `{ "type": "POLL_UPDATED", ... }` to `/topic/groups/{groupId}`.

### gRPC
- **Server (`:9092`) — `circleup.chat.ChatPollService`** (`src/main/proto/chat.proto`, secured by `x-internal-token`)
  - `CreateEventPoll` (idempotent via unique `event_id`)
  - `NotifyPollUpdated` (invalidates cache + broadcasts poll updates made outside chat)
- **Client → `group-service` (`:9090`) — `circleup.group.GroupMembership`** (forwards user JWT; supports backward-compatible `MemberInfo`)
- **Client → `event-service` (`:9093`) — `circleup.event.EventPollService`** (forwards user JWT): `SubmitVote`, `GetPollSummaries`, `GetEventPollDetails`

## Configuration

| Variable | Local default | Purpose |
|---|---|---|
| `SERVER_PORT` | `8084` | HTTP & WebSocket port (`8085` host in Docker Compose) |
| `CHAT_SERVICE_GRPC_PORT` | `9092` | Internal gRPC server port |
| `CHAT_DATABASE_URL` | `jdbc:postgresql://localhost:5432/chats_db` | Chat PostgreSQL DB |
| `DB_USERNAME` / `DB_PASSWORD` | `circleup` / empty | PostgreSQL credentials |
| `SPRING_DATA_REDIS_HOST` / `PORT` | `localhost` / `6379` | Valkey cache & event stream |
| `GROUP_SERVICE_GRPC_HOST` / `PORT` | `localhost` / `9090` | `group-service` gRPC |
| `EVENT_SERVICE_GRPC_HOST` / `PORT` | `localhost` / `9093` | `event-service` gRPC |
| `INTERNAL_GRPC_TOKEN` | `circleup-dev-internal-token` | Shared token for `event-service` → `chat-service` RPCs |
| `JWT_PUBLIC_KEY_PATH` | required | Path to RS256 public key PEM |
| `EUREKA_CLIENT_SERVICEURL_DEFAULTZONE` | `http://localhost:8761/eureka/` | Eureka server |
| `CIRCLEUP_EVENTS_ENABLED` | `true` | Enable Valkey stream listener (`circleup:group-events`) |
| `CHAT_CACHE_ENABLED` | `true` | Enable Valkey cache-aside (graceful fail-open if down) |

## Valkey Keys

| Key | TTL | Invalidated / Updated |
|---|---|---|
| `chat:group:{groupId}:member:{userId}` | `5m` | Deleted on `MEMBER_REMOVED`, `MEMBER_ADDED`, `GROUP_DELETED` |
| `chat:group:{groupId}:members` | `5m` | Deleted on `MEMBER_REMOVED`, `MEMBER_ADDED`, `GROUP_DELETED` |
| `chat:user:{userId}:name` | `15m` | Updated from JWT `name` or `GetMembers` |
| `chat:group:{groupId}:recent` | `5m` | Appended/trimmed on send (`myVote` stripped), deleted on `GROUP_DELETED` / poll update |
| `chat:poll:{eventId}:details` | `10m` | Set on create/update, invalidated on poll update |
| `chat:poll:{eventId}:counts` | `1m` | Updated on vote and `NotifyPollUpdated` |

## Run Locally & Run Tests

```bash
# Run unit & STOMP integration tests (no Docker needed)
./mvnw test

# Run the service locally
export DB_PASSWORD='<your-password>'
export JWT_PUBLIC_KEY_PATH='/path/to/jwt_public.pem'
./mvnw spring-boot:run
```

> **Sibling service changes:** Changes required in `group-service`, `event-service`, `authentication-service`, `api-gateway`, `docker-compose.yml`, and `postgres/init/01-create-databases.sql` are documented in [`integration/sibling-services.md`](integration/sibling-services.md) because only `chat_service/` was mounted in the editor workspace. `notification-service` requires **no changes**.

## Testing With Two Users (Including Offline & Reconnect)

Open the built-in dependency-free test page in **two browser tabs**:
- Through API Gateway: `http://localhost:8085/chat-service-test.html` (set API Base URL to `http://localhost:9080`), or
- Directly against chat-service: `http://localhost:8084/chat-service-test.html` (local) / `http://localhost:8085/chat-service-test.html` (Docker).

1. **Log in / paste JWTs**: Tab 1 as **User A**, Tab 2 as **User B** (both members of the same group UUID).
2. **Connect both tabs** to the same Group UUID. Both receive history oldest-first with `#id`, sender username, timestamp, and message type.
3. **Real-time chat**: Send messages from Tab 1 and Tab 2. Confirm messages appear immediately in both tabs with strictly increasing `#id`.
4. **Offline & reconnect (no gaps / no duplicates)**:
   - On Tab 2, click **Simulate Offline** (note `newestId (cursor)` in the sidebar).
   - From Tab 1, send 3–5 messages (and optionally create an event poll / vote).
   - On Tab 2, click **Reconnect & Sync**.
   - Tab 2 reconnects over WebSocket, buffers live frames, fetches `GET /groups/{groupId}/messages?afterId=<cursor>`, deduplicates by numeric `#id`, and shows all missed messages **in exact order with zero gaps or duplicates**.
5. **Scroll back**: Click **Load Older** to paginate backward using `beforeId=<oldestId>`.
6. **Event polls**: Create an event in `event-service` for that group → poll card appears in both tabs. Vote `YES` / `NO` / `MAYBE` in Tab 1 → Tab 2 updates live. Change vote in Tab 1 → counts recalculate (one vote per user). Vote externally via `PUT /events/{eventId}/rsvp` → both tabs update live.
7. **Removed member**: Remove User B from the group → User B's cache entry is evicted and active WebSocket closes (`1008`); reconnecting or reading history returns `403`.
8. **Valkey down**: Stop Valkey (`docker compose stop valkey`) → sending messages, reading history, and voting continue working directly against PostgreSQL / owning gRPC services.
