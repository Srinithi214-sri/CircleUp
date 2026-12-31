# CircleUp Chat Features Report

Branch: `chat-features`  
Date: 2026-12-29

This report documents only the features implemented, files modified, and checks actually run. `notification-service` was **not** modified.

---

## 1. Architecture Diagram

```mermaid
flowchart LR
    Browser["React Frontend (Vite)"]
    APISIX["APISIX Gateway (:9080)"]
    Chat["chat-service (:8084 / gRPC :9092)"]
    Group["group-service (:8082 / gRPC :9090)"]
    Media["media-service (:8085)"]
    Event["event-service (:8083 / gRPC :9093)"]
    PG["PostgreSQL (chats_db)"]
    Valkey["Valkey (Redis)"]
    S3["SeaweedFS (S3)"]

    Browser -- "REST (JWT) & STOMP /chat/ws" --> APISIX
    APISIX -- "priority 10 routes + WS" --> Chat
    APISIX -- "POST /api/media, GET /download,/thumbnail" --> Media
    Chat -- "gRPC IsMember / GetMembers" --> Group
    Chat -- "gRPC polls" --> Event
    Chat -- "GET /api/media/{id} (Bearer JWT)" --> Media
    Chat -- "Flyway V1-V7, FTS GIN" --> PG
    Chat -- "Cache + atomic Lua rate limit" --> Valkey
    Media -- "Images + thumbnails" --> S3
    Media -- "gRPC IsMember" --> Group
```

### STOMP Send, Ack, Delivery & Read Flow

```mermaid
sequenceDiagram
    participant A as Sender (Browser)
    participant C as chat-service
    participant R as Valkey
    participant DB as PostgreSQL (chats_db)
    participant M as media-service
    participant B as Recipient (Browser)

    A->>C: STOMP SEND /app/groups/{g}/chat.send {content, replyToMessageId, clientMessageId, attachmentIds}
    C->>R: Atomic Lua INCR + PEXPIRE chat:rl:send:{userId}
    alt Rate limit exceeded
        C-->>A: /user/queue/errors {code: "RATE_LIMITED"} (socket stays open)
    else Allowed
        C->>C: Verify group membership (gRPC/cache) & reply target group
        opt Has attachmentIds
            C->>M: GET /api/media/{mediaId} (Bearer JWT)
            M-->>C: Metadata (groupId verified)
        end
        C->>DB: Insert chat_messages + chat_message_attachments
        C-->>B: /topic/groups/{g} (MessageResponse)
        C-->>A: /topic/groups/{g} (MessageResponse)
        C-->>A: /user/queue/acks {clientMessageId, messageId, status: "SAVED"}
        B->>C: PUT /groups/{g}/delivered {lastDeliveredMessageId}
        C-->>A: /topic/groups/{g} DELIVERY_RECEIPT_UPDATED
        B->>C: PUT /groups/{g}/read {lastReadMessageId}
        C-->>A: /topic/groups/{g} READ_RECEIPT_UPDATED
    end
```

---

## 2. Foundation Changes (Flyway, CORS, JWT Role)

- **Decision:** Replaced `ddl-auto: update` + `schema.sql` with Flyway (`baseline-on-migrate: true`, `baseline-version: 0`, `ddl-auto: validate`) matching `event-service`. Extracted optional `role` claim from JWT in `CurrentUserProvider` and `StompAuthenticationInterceptor`. Disabled duplicate Spring Security REST CORS in `SecurityConfiguration` so APISIX owns CORS centrally without duplicate `Access-Control-Allow-Origin` headers (WebSocket origin checks remain on `/chat/ws`).
- **Why:** Safe, reproducible PostgreSQL migrations for triggers/GIN indexes/constraints; enables platform `ADMIN` moderation checks without changing `group.proto`; prevents direct-to-service CORS errors on edit/delete/report endpoints.
- **Files:**
  - `chat_service/pom.xml` (added `spring-boot-starter-flyway`, `flyway-database-postgresql`, `spring-boot-testcontainers`, `testcontainers-postgresql`)
  - `chat_service/src/main/resources/application.yml`
  - `chat_service/src/main/resources/db/migration/V1__baseline_chat_schema.sql`
  - `chat_service/src/main/java/com/example/chat/security/{AuthenticatedUser,CurrentUserProvider,SecurityConfiguration}.java`
  - `chat_service/src/main/java/com/example/chat/websocket/StompAuthenticationInterceptor.java`
  - `frontend/src/auth.js` (exposes `role` on `readSession()`)

---

## 3. Feature Summary

### P0.1 — Report Abusive Messages & Moderation Workflow
- **Design & Why:** Separate `message_reports` table with `UNIQUE (message_id, reporter_id)` preserves multi-reporter audit trails and prevents duplicate report spam. Platform `ADMIN` (via JWT `role` claim) moderates the queue and can soft-delete actioned messages without changing `group-service` proto contracts.
- **DB Migration:** `chat_service/src/main/resources/db/migration/V2__create_message_reports.sql`
- **Backend Files:** `chat_service/src/main/java/com/example/chat/report/{ReportStatus,ReportReason,MessageReport,MessageReportRepository,ReportMessageRequest,ReviewReportRequest,MessageReportResponse,MessageModerationService,MessageModerationController}.java`
- **Frontend Files:** `frontend/src/features/chat/components/ReportMessageDialog.jsx`, `frontend/src/features/chat/pages/ModerationPage.jsx`, `frontend/src/App.jsx` (`/moderation`), `frontend/src/features/chat/components/GroupChatPanel.jsx`
- **Endpoints:**
  - `POST /groups/{groupId}/messages/{messageId}/reports` (group member; blocks self-report `400` and duplicates `409`)
  - `GET /groups/{groupId}/reports/mine` (group member; own reports only)
  - `GET /moderation/reports?status=&limit=` (platform `ADMIN` only)
  - `PATCH /moderation/reports/{reportId}` (platform `ADMIN` only; `OPEN -> UNDER_REVIEW -> ACTIONED|DISMISSED`; `ACTIONED` with `deleteMessage: true` soft-deletes and broadcasts `MESSAGE_DELETED`)
- **How to Test:** `chat_service/src/test/java/com/example/chat/report/MessageModerationServiceTest.java`

### P0.2 — Rate Limit STOMP `SEND` per User (Valkey)
- **Design & Why:** Atomic Redis/Valkey Lua script (`INCR` + conditional `PEXPIRE` in one round-trip) avoids the race condition of separate commands and works across multiple `chat-service` replicas. Checked inside controllers (so `ChatWebSocketExceptionHandler` sends `RATE_LIMITED` on `/user/queue/errors` without closing the socket). Separate buckets for sends (`chat:rl:send:{userId}`, default `20 / 10s`) and typing (`chat:rl:typing:{userId}`, default `15 / 10s`). Fails open with a warning log if Valkey is unreachable.
- **Backend Files:** `chat_service/src/main/java/com/example/chat/ratelimit/StompRateLimiter.java`, `chat_service/src/main/java/com/example/chat/websocket/ChatMessageController.java`, `chat_service/src/main/resources/application.yml`
- **How to Test:** `StompRateLimiterTest`, `ChatMessageControllerTest`

### P1.1 & P1.2 — Read Receipts & Delivery Status
- **Design & Why:** Monotonic watermark table `chat_group_read_state (group_id, user_id, last_delivered_message_id, last_read_message_id, delivered_at, read_at)` avoids `O(messages × members)` join-table explosion. Optional `client_message_id` (unique partial index per `(group_id, sender_id, client_message_id)`) supports optimistic `sending` state, idempotent retries, and server `SAVED` acks on `/user/queue/acks`.
- **DB Migration:** `chat_service/src/main/resources/db/migration/V3__read_receipts_and_delivery_status.sql`
- **Backend Files:** `chat_service/src/main/java/com/example/chat/receipt/{ChatGroupReadState,ChatGroupReadStateId,ChatGroupReadStateRepository,ReadStateResponse,ReadReceiptService,ReadReceiptController}.java`, `ChatMessageController.java`, `GroupSubscriptionAuthorizationInterceptor.java`
- **Frontend Files:** `chatSocket.js` (`/user/queue/acks`), `chatUtils.js` (`applyAck`, `computeMessageDeliveryStatus`), `MessageItem.jsx` (`…`, `✓`, `✓✓`, blue `✓✓`), `GroupChatPanel.jsx`
- **Endpoints / STOMP:** `PUT /groups/{groupId}/read`, `PUT /groups/{groupId}/delivered`, `GET /groups/{groupId}/read`, subscribe `/user/queue/acks`, broadcasts `READ_RECEIPT_UPDATED` / `DELIVERY_RECEIPT_UPDATED` on `/topic/groups/{groupId}`.
- **How to Test:** `ReadReceiptServiceTest`, `chat.test.js`

### P1.3 — Replies
- **Design & Why:** Nullable self-referencing FK `reply_to_message_id` on `chat_messages`. `ChatMessageService` enforces the replied-to message belongs to the same `groupId` (`400 INVALID_REPLY_TARGET`) and hydrates a lightweight `ReplyPreview` (masking soft-deleted targets as `"This message was deleted"`).
- **DB Migration:** `chat_service/src/main/resources/db/migration/V4__message_replies.sql`
- **Backend Files:** `ReplyPreview.java`, `ChatMessage.java`, `MessageRequest.java`, `MessageResponse.java`, `ChatMessageService.java`
- **Frontend Files:** `MessageItem.jsx`, `MessageInput.jsx`, `GroupChatPanel.jsx`
- **How to Test:** `ChatMessageFeaturesTest`

### P1.4 — Edit Message
- **Design & Why:** In-place edit on `content` with `edited_at` timestamp (sender only, rejects deleted messages `409` and non-`TEXT`/`ATTACHMENT` types `400`). Evicts `chat:group:{groupId}:recent` in Valkey and broadcasts `MESSAGE_EDITED`.
- **DB Migration:** `chat_service/src/main/resources/db/migration/V5__message_edit_and_soft_delete.sql`
- **Endpoint:** `PATCH /groups/{groupId}/messages/{messageId}`
- **Backend Files:** `ChatMessage.java`, `ChatMessageEvent.java`, `ChatMessageService.java`, `ChatHistoryController.java`
- **Frontend Files:** `api.js`, `chatUtils.js` (`applyMessageEdit`), `MessageItem.jsx`, `MessageInput.jsx`, `GroupChatPanel.jsx`

### P1.5 — Soft Delete with Tombstone
- **Design & Why:** Sets `deleted_at` and `deleted_by` instead of hard-deleting, preserving replies, read watermarks, and moderation evidence. All API/WS/reply responses mask content as `"This message was deleted"` and strip attachments/metadata/poll data. Evicts recent-messages Valkey cache and broadcasts `MESSAGE_DELETED`.
- **Endpoint:** `DELETE /groups/{groupId}/messages/{messageId}` (sender only; moderators also call `softDeleteByModerator`)
- **How to Test:** `ChatMessageFeaturesTest`

### P1.6 — Attachments (Reusing `media-service` + SeaweedFS)
- **Design & Why:** Client uploads directly to `media-service` (`POST /api/media?groupId=...`) and sends `attachmentIds` in STOMP `chat.send`. `chat-service` validates each `mediaId` by forwarding the user's Bearer JWT to a minimal new `GET /api/media/{mediaId}` metadata-only endpoint on `media-service` (rejecting personal or cross-group images with `403`).
- **DB Migration:** `chat_service/src/main/resources/db/migration/V6__message_attachments.sql`
- **Backend Files:**
  - `media-service/src/main/java/com/circleup/media_service/service/MediaService.java` (`getMetadata`)
  - `media-service/src/main/java/com/circleup/media_service/controller/MediaController.java` (`GET /api/media/{mediaId}`)
  - `chat_service/src/main/java/com/example/chat/attachment/{AttachmentResponse,ChatMessageAttachment,ChatMessageAttachmentRepository,MediaMetadataClient,RestMediaMetadataClient}.java`
  - `docker-compose.yml` (`MEDIA_SERVICE_URL: http://media-service:8085`)
- **Frontend Files:** `AttachmentThumb.jsx` (fetches authenticated thumbnail/download blobs via existing `features/media/api.js`), `MessageInput.jsx` (file picker + upload chips), `MessageItem.jsx`

### P1.7 — PostgreSQL Full-Text Search
- **Design & Why:** Generated stored `tsvector` column (`search_vector`) with partial GIN index (`WHERE deleted_at IS NULL`) keeps search synchronized automatically on insert/edit with zero extra infrastructure. Every requested `groupId` is checked via `GroupAccessService.isMember` (capped at 50 groups).
- **DB Migration:** `chat_service/src/main/resources/db/migration/V7__message_search_vector.sql`
- **Endpoint:** `GET /chat/search?q=&groupIds=&limit=&offset=`
- **Backend Files:** `ChatMessageRepository.java` (`searchInGroups`), `ChatMessageService.java`, `ChatHistoryController.java`
- **Frontend Files:** `ChatSearchBar.jsx`, `GroupChatPanel.jsx`

### P2 — Typing Indicators
- **Design & Why:** Ephemeral STOMP events (never stored in PostgreSQL) with 5-second server-computed `expiresAt` and client-side expiry sweep. Separate Valkey rate limit bucket prevents typing events from interfering with chat sends. Frontend debounces `typing: true` (max once per 2s) and sends `typing: false` on idle/send/clear/unmount.
- **Backend Files:** `TypingController.java`, `GroupSubscriptionAuthorizationInterceptor.java`
- **STOMP Destinations:** send `/app/groups/{groupId}/typing`, subscribe `/topic/groups/{groupId}/typing` (both check group membership)
- **Frontend Files:** `chatSocket.js`, `chatUtils.js` (`formatTypingText`), `MessageInput.jsx`, `GroupChatPanel.jsx`

### APISIX Gateway Updates (`api-gateway/apisix.yaml`)
- Added `priority: 10` routes under `chat-history`: `/groups/*/messages/*`, `/groups/*/messages/*/reports`, `/groups/*/read`, `/groups/*/delivered`, `/groups/*/reports/mine`.
- Added under `chat-summaries`: `/chat/search`, `/moderation/reports`, `/moderation/reports/*`.

---

## 4. Verification Results (Actual Runs)

| Check | Command | Result |
|---|---|---|
| `chat_service` full test suite | `chat_service/mvnw -f chat_service/pom.xml -o -Daether.syncContext.named.factory=noop test` | **73 run, 0 failed, 0 errors, 2 skipped** (`ChatPostgresIntegrationTest` skipped: Docker daemon unavailable in sandbox) |
| `media-service` unit test | `bash media-service/mvnw -f media-service/pom.xml -o -Daether.syncContext.named.factory=noop test -Dtest=MediaMetadataServiceTest` | **Blocked offline**: `software.amazon.awssdk:s3:2.31.54` not cached in local `.m2` |
| Frontend unit tests | `node --test src/auth.test.js src/features/chat/chat.test.js` (Node `v22.24.0`) | **19/19 passed** (0 failed) |
| Frontend production build | `npm run build` | **Passed** (`219 modules transformed`, `✓ built in 462ms` after `npm install` added missing `maplibre-gl`) |
| Docker Compose validation | `docker compose config --quiet` | **Passed** (exit 0) |
| `notification-service` untouched | `git status -s` | **Confirmed** (zero modified/untracked files under `notification-service/`) |

---

## 5. Known Limitations & Next Steps

1. **Attachments are images only** (`JPEG`, `PNG`, `GIF`, `WebP`, max 10 MB) because `media-service` enforces image magic-byte checks. Supporting PDFs/videos/audio requires extending `media-service`.
2. **PostgreSQL integration tests skipped in sandbox:** Run `ChatPostgresIntegrationTest` on a machine with Docker running to execute Flyway `V1`–`V7`, `ddl-auto=validate`, and `tsvector`/GIN search queries against live PostgreSQL 16.
3. **`media-service` offline build:** Run `media-service` tests/build in an environment with Maven Central access (or Docker build) to verify `MediaMetadataServiceTest` and `GET /api/media/{mediaId}`.
4. **Rebuild images when ready:** Rebuild `chat-service`, `media-service`, and `frontend`, and restart APISIX to load the updated `apisix.yaml` routes.
5. **Optional enhancement:** Extend `group-service/group.proto` if you later want group `OWNER`/`ADMIN` users to moderate reports scoped to their own group in addition to platform `ADMIN`s.
