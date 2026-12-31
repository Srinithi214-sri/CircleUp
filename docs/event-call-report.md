# CircleUp Event Edit, Reminders & Event Calls Report

This report documents only what was built, migrated, tested, and verified across Phases 0–6 on branch `chat-features`.

## 1. Design & Architecture

- **Strict service boundaries:** Each service owns its own database (`events_db` for `event-service`, `calls_db` for `call-service`). `call-service` never accesses `events_db`; it calls `event-service` over gRPC (`circleup.event.EventPollService/GetEventCallContext`, port `9093`) with the caller's forwarded Bearer JWT.
- **No changes to `notification-service`:** Live reminders (`EVENT_REMINDER`) and call state updates (`CALL_STARTED`, `CALL_ENDED`, `CALL_JOINED`) publish to the existing Valkey stream `circleup:realtime-events`, which `notification-service` already relays to `/user/queue/updates` and `/topic/groups/{groupId}`.
- **Authentication & authorization:** User identity always comes from the verified RS256 JWT `userId` claim — never from request bodies or query parameters.
- **Policy:** **Only the event creator** can start an event call (not group admins). Only `YES` group members (and the event creator) can join an active call or see it in `GET /api/calls/active`. Only the call host can end a call.
- **UTC storage:** All event times, reminder schedules, call timestamps, and participant timestamps are stored in UTC (`TIMESTAMPTZ`) and converted to/from the user's or event's IANA time zone in the UI/messages.
- **Theme:** The Call History UI (`/calls`) strictly reuses the existing CircleUp blue & warm paper design tokens (`--blue`, `--paper`, `--field`, `--line`, `--ink`, `--muted`, `--error`, `--blue-tint`, `--paper-tint`, `--display`, `--body`).

```mermaid
sequenceDiagram
  autonumber
  actor Creator
  actor YesMember as YES Member
  participant UI as Frontend (React)
  participant GW as APISIX (:9080)
  participant CS as call-service (:8088)
  participant ES as event-service (:8083 / gRPC :9093)
  participant VK as Valkey (realtime-events)
  participant NS as notification-service (:8086)
  participant LK as LiveKit

  Creator->>UI: Click "Start call" on event poll card
  UI->>GW: POST /api/events/{eventId}/calls
  GW->>CS: Forward with Bearer JWT
  CS->>ES: gRPC GetEventCallContext(eventId)
  ES-->>CS: groupId, createdBy, title, status, yesUserIds
  CS->>CS: Verify creator == caller; insert calls + call_participants (unique active per event)
  CS->>VK: Publish CALL_STARTED (group + YES users)
  VK->>NS: Relay to /topic/groups/{groupId} & /user/queue/updates
  NS-->>YesMember: Event card updates live -> shows "Join"
  CS->>LK: Sign room token (event-{eventId})
  CS-->>Creator: 201 Created { callId, roomName, url, token }
  YesMember->>UI: Click "Join" (live or after refresh/login)
  UI->>GW: POST /api/calls/{callId}/join
  GW->>CS: Verify group member + YES RSVP
  CS-->>YesMember: 200 OK { token }
```

## 2. Database Changes (Flyway)

### `events_db` (`event-service`)
- **`V3__timezone_recurrence_deadline_and_scheduled_jobs.sql`** (existing foundation reused across Phases 1–2):
  - Added IANA `time_zone`, `recurrence_rule`, `recurrence_count`, `rsvp_deadline`, `reminder_offsets_minutes` to `events`.
  - Created `event_scheduled_jobs` (`FOR UPDATE SKIP LOCKED` claiming, `idempotency_key`, lease recovery, exponential backoff).
- **`V4__event_reminder_deliveries.sql`** (Phase 2):
  - Created `event_reminder_deliveries` with `UNIQUE (job_id, user_id)` so retries only resend to users whose delivery failed and never repeat already-`SENT` users.

### `calls_db` (`call-service`)
- **`postgres/init/01-create-databases.sql`:** Added `CREATE DATABASE calls_db;`.
- **`V1__create_calls_schema.sql`** (Phase 3):
  - `calls`: `call_id` (PK), `event_id`, `group_id`, `event_title`, `host_user_id`, `host_name`, `room_name`, `status` (`ACTIVE`/`ENDED`), `ended_reason` (`HOST_ENDED`/`ALL_LEFT`), `started_at`, `ended_at`, `updated_at`.
  - Partial unique index **`uk_calls_one_active_per_event`** on `calls (event_id) WHERE status = 'ACTIVE' AND event_id IS NOT NULL` (enforces one active call per event under concurrent starts).
  - `call_participants`: composite PK `(call_id, user_id)`, `invited`, `status` (`INVITED`/`JOINED`/`LEFT`/`MISSED`), `joined_at`, `left_at`, `updated_at`.

Live PostgreSQL 17.12 verification:
- `event-service` migrated `v2 -> v3 -> v4` cleanly.
- `call-service` migrated `<< Empty Schema >> -> v1` cleanly on `calls_db`.

## 3. Files Changed / Added

### Backend
- **Gateway & Compose:**
  - `api-gateway/apisix.yaml` — routed `/api/events`, `/api/events/*` to `event-service` (`priority: 10`), and `/calls/*`, `/api/calls`, `/api/calls/*`, `/api/events/*/calls` to `call-service` (`priority: 20`).
  - `docker-compose.yml` — configured `call-service` with `calls_db`, `EVENT_SERVICE_GRPC_TARGET=static://event-service:9093`, host port `8089:8088` (avoids colliding with `media-service` `8088:8085`).
  - `postgres/init/01-create-databases.sql` — added `calls_db`.
- **`event-service`:**
  - `src/main/java/com/example/controller/EventController.java` — mapped `/api/events/{eventId}` for `GET` and `PUT`.
  - `src/main/java/com/example/service/EventService.java` — reschedules/cancels pending reminders when time, reminder offsets, or venue changes; preserves existing RSVPs.
  - `src/main/java/com/example/service/EventReminderDispatcher.java` — reads current `YES` RSVPs at send time, tracks per-user status in `event_reminder_deliveries`, retries only failed users.
  - `src/main/java/com/example/entity/EventReminderDelivery.java` & `src/main/java/com/example/repository/EventReminderDeliveryRepository.java`.
  - `src/main/proto/event.proto` & `src/main/java/com/example/service/EventPollGrpcService.java` — added `GetEventCallContext` RPC (checks group membership via forwarded JWT).
  - `src/main/resources/db/migration/V4__event_reminder_deliveries.sql`.
  - Tests: `EventControllerWebMvcTest`, `EventServiceTest`, `EventReminderSchedulerTest`, `EventPollGrpcServiceTest`.
- **`call-service`:**
  - `pom.xml`, `src/main/resources/application.properties`, `src/main/resources/db/migration/V1__create_calls_schema.sql`, `src/main/proto/event.proto`.
  - `src/main/java/com/circleup/call_service/`: `CallRecord`, `CallParticipant`, `CallParticipantId`, `CallRecordRepository`, `CallParticipantRepository`, `EventAccessClient`, `EventCallService`, `EventCallController`, plus extensions to `LiveKitTokens`, `LiveKitRooms`, `CallEvents`.
  - Tests: `EventCallServiceTest`, `CallControllerTest`.

### Frontend
- **Events (Phase 1):**
  - `src/features/events/api.js` (`PUT /api/events/{eventId}`), `src/features/events/timeUtils.js` (DST-safe UTC conversions), `src/features/events/PlanEventDialog.jsx` (pre-filled edit mode), `src/features/events/events.test.js`.
- **Calls & Live Updates (Phases 3–5):**
  - `src/features/calls/api.js` (`startEventCall`, `joinCallById`, `leaveCallById`, `endCallById`, `getActiveCalls`, `getCallHistory`).
  - `src/features/calls/activeCalls.js` (`indexActiveCallsByEvent`, `applyLiveCallEvent`, `resolveEventCallAction`).
  - `src/features/calls/historyUtils.js` (`partitionCalls`, `filterCalls`, `formatDuration`, `formatCallTime`, `formatCallFullTime`, `formatEndedReason`).
  - `src/features/calls/CallPage.jsx` (`/calls/:callId` event call support, leave on disconnect, host-only **End call for all**).
  - `src/features/calls/CallHistoryPage.jsx` & `src/features/calls/calls.css` (two-column `/calls` page, single column on mobile, CircleUp theme).
  - `src/features/calls/calls.test.js`.
- **Chat, Sidebar & Routing:**
  - `src/features/chat/components/GroupChatPanel.jsx`, `MessageList.jsx`, `MessageItem.jsx`, `src/features/chat/chat.css` (creator-only `Edit`, creator-only `Start call`, live `Join` for `YES` users + creator, `subscribeGroup` live `CALL_STARTED`/`CALL_ENDED` handling).
  - `src/features/groups/components/Icons.jsx`, `Sidebar.jsx`, `GroupsLayout.jsx`, `groups.css`, `src/features/groups/pages/CirclePage.jsx`, `src/App.jsx` (**Call history** card beside **Chats** and **Invite**, `/calls` route).

## 4. Endpoints & Status Codes

| Method & Path | Service | Auth / Rule | Status Codes |
|---|---|---|---|
| `PUT /api/events/{eventId}` | `event-service` | Authenticated event creator | `200` updated, `400` validation error, `401` unauthenticated, `403` non-creator, `404` missing event, `409` cancelled/completed |
| `GET /api/events/{eventId}` | `event-service` | Authenticated group member | `200` event, `401` unauthenticated, `403` non-member, `404` missing event |
| `POST /api/events/{eventId}/calls` | `call-service` | Event creator starts; active call returned to authorized caller | `201` created, `200` already active, `401` unauthenticated, `403` non-creator / outsider / non-`YES`, `404` missing event, `409` non-`SCHEDULED` event |
| `POST /api/calls/{callId}/join` | `call-service` | Group member with `YES` RSVP or event creator | `200` with LiveKit token, `401` unauthenticated, `403` non-`YES` / non-member, `404` missing call, `409` call ended |
| `POST /api/calls/{callId}/leave` | `call-service` | Authenticated participant | `200` (`ENDED`/`ALL_LEFT` when last leaves), `401` unauthenticated, `404` missing call |
| `POST /api/calls/{callId}/end` | `call-service` | Call host only | `200` (`ENDED`/`HOST_ENDED`), `401` unauthenticated, `403` non-host, `404` missing call |
| `GET /api/calls/active[?groupId=...]` | `call-service` | Authenticated; returns only calls caller can join | `200` JSON array, `401` unauthenticated |
| `GET /api/calls/history?page=&size=` | `call-service` | Authenticated; caller's own participation rows | `200` paginated `{ items, page, size, totalItems, totalPages, hasMore }`, `401` unauthenticated |

## 5. Verification Results (Actually Run)

### Automated Unit & Slice Tests
- **`event-service`:** Full Maven test suite **68/68 passed** (`BUILD SUCCESS`), plus `EventPollGrpcServiceTest` **6/6 passed** after adding 2 `getEventCallContext` tests (70 total tests across the service).
- **`call-service`:** Maven test suite **15/15 passed** (`CallsTest` 3, `EventCallServiceTest` 7, `CallControllerTest` 5; `BUILD SUCCESS`).
- **`frontend`:** `node --test src/auth.test.js src/features/chat/chat.test.js src/features/events/events.test.js src/features/calls/calls.test.js` **27/27 passed**; `npm run build` **passed** (`225 modules transformed`, `606ms`).
- **Config:** `docker compose config --quiet` passed.
- **`notification-service`:** `git status -s notification-service/` returned empty (untouched).

### Live Multi-User E2E Verification (APISIX `http://localhost:9080`)
Ran 4 distinct accounts (`creator`, `yes`, `no`, `outsider`) against live `postgres`, `valkey`, `eureka-server`, `authentication-service`, `group-service`, `event-service`, `call-service`, `chat-service`, `notification-service`, and `apisix` — **39/39 checks passed** (event `36a25a26-38f5-4a8b-8566-6455a24f9a0a`):
- Auth & group setup: login for all 4 users (`200`), group create (`200`), invite code (`200`), YES & NO join (`200`).
- Events & Edit: create event with `Asia/Kolkata` + 30m reminder (`201`), RSVPs `YES`/`NO` (`200`), edit unauthenticated (`401`), edit non-creator (`403`), edit creator with new title/venue/time/60m reminder (`200`), RSVPs preserved (`yesCount=2`, `noCount=1`).
- Reminder DB verification in `events_db.event_scheduled_jobs`: old 30m job automatically marked **`CANCELLED`**, new 60m job created **`PENDING`** with updated venue (`Ground B`) and localized time (`30 Dec, 15:58 IST`).
- Calls lifecycle & auth: start unauthenticated (`401`), start non-creator YES (`403`), start outsider (`403`), start creator (`201` with LiveKit token), duplicate start (`200` returning same `callId`).
- Active calls: unauthenticated (`401`), YES sees call with `alreadyJoined=false` (`200`), NO sees `[]` (`200`), outsider sees `[]` (`200`).
- Join & End: join NO (`403`), join outsider (`403`), join YES (`200` with LiveKit token), end non-host (`403`), end host (`200`, `ENDED`/`HOST_ENDED`), join ended call (`409`), active calls after end (`200 []`).
- Missed & Auto-end: second call started & ended without YES joining -> `MISSED` in YES history; third call started & creator left -> `ENDED`/`ALL_LEFT`.
- Call history: unauthenticated (`401`), creator sees 3 `OUTGOING` calls (`200`), YES sees `INCOMING` for call 1 and `MISSED` for calls 2 & 3 (`200`), NO sees `totalItems=0` (`200`).
- `calls_db.calls` verified 3 persisted UTC rows (`2 HOST_ENDED`, `1 ALL_LEFT`).

## 6. Known Gaps & Manual Checks Still Recommended

1. **Two-browser live WebRTC audio/video check:** Token minting (`LiveKitTokens`) and room authorization were verified end-to-end, but actual media streaming (mic/camera/audio between two real browser tabs) and live 3-second dropped-connection cleanup against LiveKit Cloud still need a manual browser test.
2. **Participant display names in Call History:** Non-host, non-self participants in `CallHistoryPage.jsx` currently display `"Circle member"` because `call-service` stores only `user_id` and does not fetch user profiles from `authentication-service`/`group-service`.
3. **Dark mode:** Intentionally omitted on `/calls` per user instruction to maintain the existing CircleUp blue & warm paper theme.
4. **Live reminder push delivery:** Rescheduling/cancellation of `event_scheduled_jobs` was verified in live PostgreSQL and live `YES`-only filtering + partial-failure retry were verified in `EventReminderSchedulerTest`, but waiting for a live wall-clock reminder tick to deliver to a connected browser was not run in the fast E2E script.
5. **Existing deprecation warning:** `CallEvents.java` uses a deprecated `XAddOptions` API (pre-existing code, does not affect behavior).
