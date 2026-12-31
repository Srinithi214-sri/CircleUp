# notification-service

This service does two jobs:

1. **Notifications** (the bell): saves "Asha added an expense" for each member who should see it, lists them, and marks them as read. Stored in Postgres (`notify_db`).
2. **Live updates** over WebSocket: pushes things to browsers so nobody has to refresh. That covers new notifications, chat messages, "you were removed from this group", and the signalling messages a video call needs to get started. This part stores nothing; it only delivers to whoever is connected right now.

```
 who calls it                         what it does                     what it uses
 browsers   REST /notifications  ──▶  save and list notifications ──▶  Postgres notify_db
 expense-service   gRPC :9091    ──▶                              ──▶  group-service (gRPC: who is a member)
 browsers   WebSocket /notification/ws ◀─▶  live updates, call signals  ◀──  Valkey (circleup:realtime-events, ...)
```

- Port: **8086** for REST and the WebSocket, **9091** for gRPC
- Registers in Eureka as **NOTIFICATION-SERVICE**
- Health: `GET /actuator/health` (checks the database; Valkey is left out on purpose, see section 5)

The code keeps the two jobs apart: the notification side is in `controller`, `service`, `events`, `model` and friends; everything WebSocket is under `realtime/`.

---

## 0. Notifications (the bell)

| Request | What it does |
|---|---|
| `GET /notifications` | Your 50 newest notifications, newest first |
| `PATCH /notifications/{id}/read` | Marks one of yours as read |
| `PATCH /notifications/read` | Marks all of yours as read |
| `GET /notifications/preferences` | Your settings: `{ "disabledTypes": ["CHAT"], "mutedGroupIds": ["..."] }` |
| `PUT /notifications/preferences/disabled-types` | Which types to turn off, all at once: `{ "disabledTypes": ["CHAT"] }`. Types: `EVENT`, `EXPENSE`, `PAYMENT`, `CHAT`, `GROUP` |
| `PUT` / `DELETE /notifications/preferences/muted-groups/{groupId}` | Mutes / unmutes a group |
| `GET /notifications/push/public-key` | The key a browser subscribes with; `null` when pop-ups aren't set up |
| `PUT /notifications/push/subscription` | Turns pop-ups on for one browser: the browser's `PushSubscription.toJSON()` |
| `DELETE /notifications/push/subscription` | Turns them off: `{ "endpoint": "..." }` |

A type you turned off is **not saved** for you at all. A muted group's notifications are still saved and pushed; the frontend leaves them out of the bell's number and doesn't show pop-ups for them.

All need `Authorization: Bearer <token>`. Other services create notifications over gRPC; see [notification.proto](src/main/proto/notification.proto).

| gRPC call | Who sends it | Who is notified | `type` | Message |
|---|---|---|---|---|
| `SendNotification` | any service; event-service after an event is created or cancelled | every other member of the group | the one sent (`EVENT` from event-service) | the one sent, e.g. `New event: Board game night (28 Dec, 18:00)` |
| `ExpenseCreated` | expense-service, after an expense is saved | its participants, except the creator | `EXPENSE` | `New expense: Dinner (90.00)` |
| `PaymentCompleted` | expense-service, the first time a payment is marked as paid | the payer and the receiver, except whoever marked it | `PAYMENT` | to the receiver `Ravi paid you 500.00`; to the payer `Your payment of 500.00 to Meera was marked as paid` |

Changes to a group itself are not sent over gRPC: they come from group-service's events (see `events/GroupChangeNotifier`), have the type `GROUP`, and go to everyone in the group except whoever made the change. For example `Ravi joined Trip`, `Asha renamed Goa to Trip`, `Asha made you an admin of Trip` (only to that member) and `Asha removed you from Trip`.

Only group members are notified, except for that last one and a deleted group. For `PAYMENT`, `referenceId` is the settlement's id.

**Every new notification is also pushed live** to the recipient's `/user/queue/updates`, in the same shape as `GET /notifications` returns, so the frontend can add it to the list straight away:

```json
{ "type": "NOTIFICATION_CREATED",
  "payload": { "id": "...", "senderId": "...", "groupId": "...", "type": "EXPENSE",
               "message": "New expense: Dinner (90.00)", "referenceId": "...",
               "read": false, "createdAt": "2026-12-24T10:15:00Z" } }
```

**Pop-ups when CircleUp is closed (Web Push).** Each new notification is also sent, encrypted, to every browser where the recipient turned pop-ups on, unless they muted the group. It goes through the browser maker's push server (Google, Mozilla, Apple or Microsoft), and `frontend/public/sw.js` shows it. This needs `VAPID_PUBLIC_KEY` and `VAPID_PRIVATE_KEY` in `.env` (make them with `npx web-push generate-vapid-keys`); without them pop-ups are off and everything else works. Changing the keys means everyone has to turn pop-ups on again. Browsers require HTTPS for this, except on localhost.

The notification is saved first and pushed second. If the push is lost (Valkey down, browser offline), it still shows up on the next `GET /notifications`.

---

## 1. Connecting from a browser

The browser opens a WebSocket to `/notification/ws` and speaks **STOMP** on top of it. Use [`@stomp/stompjs`](https://www.npmjs.com/package/@stomp/stompjs):

```js
import { Client } from '@stomp/stompjs';

const client = new Client({
  brokerURL: 'ws://localhost:9080/notification/ws',          // through APISIX; ws://localhost:8086/notification/ws to skip the gateway
  connectHeaders: { Authorization: `Bearer ${token}` },   // the same token you send to the REST APIs
  heartbeatIncoming: 10000,
  heartbeatOutgoing: 10000,
  reconnectDelay: 5000,
});

client.onConnect = () => {
  client.subscribe('/user/queue/errors', (m) => console.warn(JSON.parse(m.body)));  // subscribe to this one first
  client.subscribe('/user/queue/updates', (m) => handleUpdate(JSON.parse(m.body)));
  client.subscribe(`/topic/groups/${groupId}`, (m) => handleGroupEvent(JSON.parse(m.body)));
};
client.onStompError = (frame) => console.error(frame.headers.message);  // bad or expired login
client.activate();
```

**Why the token goes in the CONNECT frame and not the URL or a cookie:** browsers can't set headers on a WebSocket handshake, and a token in the URL ends up in logs. STOMP's CONNECT frame is the first message after the socket opens, and it can carry headers, so the login check happens there.

What can go wrong when connecting:

| Situation | What the browser sees |
|---|---|
| No token, not `Bearer`, wrong signature, expired, or no `userId` claim | A STOMP `ERROR` frame. Its `message` header says what to do, and its body is a JSON problem (`status: 401`). Then the socket closes. |
| The token expires while connected | The socket closes with code **4001** "Your login has expired. Log in again." Get a new token and reconnect. |
| Network drop, or the service restarts | The socket closes. stompjs reconnects by itself (`reconnectDelay`); subscribe again in `onConnect`. |

**Heartbeats:** both sides send a heartbeat every 10 seconds. That's how a dead connection gets noticed, and it stops proxies (APISIX closes idle sockets after 60 s) from cutting a quiet connection.

---

## 2. What you can subscribe to

| Destination | Who can subscribe | What arrives |
|---|---|---|
| `/user/queue/updates` | anyone connected | Things meant only for you: `{ "type": "...", "payload": {...} }` |
| `/user/queue/call` | anyone connected | Call signals sent to you (see section 3) |
| `/user/queue/errors` | anyone connected | Why a subscription or a message of yours was refused |
| `/topic/groups/{groupId}` | members of that group only | Everything published to that group: `{ "type": "...", "payload": {...} }` |

`/user/queue/...` is private: Spring delivers it only to the connections of the logged-in user. You never put your own id in the destination.

`{groupId}` must be the group's UUID in **lowercase**, exactly as group-service returns it.

**Group membership is checked with group-service** (gRPC `IsMember`, sent with your own token). A "yes" is remembered for 60 seconds, so reconnecting doesn't ask again every time.

When a subscription is refused, the connection **stays open**. You get a message on `/user/queue/errors`:

```json
{ "type": "about:blank", "title": "Forbidden", "status": 403,
  "detail": "You're not a member of this group.",
  "instance": "/topic/groups/2b0c..." }
```

| status | detail |
|---|---|
| 403 | You're not a member of this group. |
| 403 | You can't subscribe to X. Use /topic/groups/{groupId} or a /user/queue/ destination. |
| 503 | Your group membership can't be checked right now. Try again in a moment. |

**Removed from a group:** when group-service says a member left or was removed, the user's subscription to that group is ended, and this arrives on `/user/queue/updates` on every connection they have open, subscribed to the group or not:

```json
{ "type": "GROUP_ACCESS_ENDED", "payload": { "groupId": "2b0c..." } }
```

The frontend should close that group's screen when it sees this.

---

## 3. Call signalling (for the Call team)

Before two browsers can talk with WebRTC, they have to swap a few messages (offer, answer, ICE candidates). This service relays those messages. The audio and video don't go through it.

**Send:**

```js
client.publish({
  destination: '/app/call.signal',
  body: JSON.stringify({
    toUserId: '6f1e...',            // who you're calling
    kind: 'OFFER',                  // RING | ACCEPT | DECLINE | OFFER | ANSWER | ICE_CANDIDATE | HANG_UP
    data: { sdp: offer.sdp },       // anything; passed through untouched
  }),
});
```

**The other person receives** on `/user/queue/call`:

```json
{ "fromUserId": "a41c...", "toUserId": "6f1e...", "kind": "OFFER", "data": { "sdp": "..." } }
```

- `fromUserId` is always taken from the sender's login. If you put a `fromUserId` in the body, it's ignored, so nobody can pretend to be someone else.
- It works when the two people are connected to different instances, because the signal travels through Valkey pub/sub (channel `circleup:call-signals`).
- **No call state is kept.** The service doesn't know whether a call is ringing or in progress. Your frontend keeps track of that. If the other person isn't connected, the signal is simply lost; time out a `RING` that gets no answer.
- A bad body (missing `toUserId` or `kind`, or an unknown `kind`) gets a `400` problem on `/user/queue/errors`, and the connection stays open.
- Sending to anything other than `/app/...` is not allowed. You get an `ERROR` frame and the connection closes.

---

## 4. Publishing an update (for every backend service)

You don't call this service. You add an entry to the Valkey stream **`circleup:realtime-events`**, and every running instance picks it up.

| Field | Value |
|---|---|
| `type` | What happened, in UPPER_SNAKE_CASE. The frontend switches on it. |
| `target` | `group:<groupId>` (everyone subscribed to that group) or `user:<userId>` (all of that user's connections) |
| `payload` | A JSON **string**. It's parsed and delivered as JSON, unchanged. |

The browser receives `{ "type": <type>, "payload": <payload as JSON> }`.

**Chat message to a group:**

```
XADD circleup:realtime-events MAXLEN ~ 10000 * type CHAT_MESSAGE target group:2b0c6d2e-0b7e-4a35-9a43-1c5f0e2d7a10 payload '{"messageId":"9d1...","senderId":"a41c...","text":"Who is bringing the snacks?","sentAt":"2026-12-24T10:15:00Z"}'
```

**Expense notification to one person:**

```
XADD circleup:realtime-events MAXLEN ~ 10000 * type EXPENSE_ADDED target user:6f1e4b8a-3c2d-4e5f-8a9b-0c1d2e3f4a5b payload '{"expenseId":"77a...","groupId":"2b0c...","description":"Dinner","amount":"1200.00","yourShare":"300.00","paidBy":"a41c..."}'
```

From Spring Boot (spring-boot-starter-data-redis):

```java
// The payload is a JSON string, so serialise your object first.
redis.opsForStream().add(StreamRecords.newRecord()
        .in("circleup:realtime-events")
        .ofMap(Map.of(
                "type", "EXPENSE_ADDED",
                "target", "user:" + userId,
                "payload", jsonMapper.writeValueAsString(event))),
        XAddOptions.maxlen(10_000).approximateTrimming(true));
```

Things to know:

- **Only people connected at that moment get it.** Each instance starts reading from new entries when it boots, and nothing is stored for people who are offline. If something must not be missed (an unread chat message, an expense), save it in your own service too. This service only makes it show up instantly.
- **Always trim the stream** (`MAXLEN ~ 10000`, as above). A stream only grows, so without this Valkey slowly fills up.
- **You decide who receives it.** For `group:` targets, membership was checked when the browser subscribed. For `user:` targets, nothing is checked; you're saying "send this to this person".
- An entry with a missing field, invalid JSON in `payload`, or a bad `target` is skipped with a warning in the log. It doesn't stop later entries.
- Keep payloads small (ids and a short summary). The browser can fetch the full details over REST.

**Retention: entries are kept for about five minutes.** Every 30 seconds this service removes every entry older than five minutes from `circleup:realtime-events` (`XTRIM circleup:realtime-events MINID = <Valkey's time - 5 min>`, exact, taken from Valkey's own clock). In practice an entry stays readable for 5 to 5.5 minutes.

- **It applies to every publisher** that uses `circleup:realtime-events`, not only to notifications. Don't trim this stream yourself (no `MAXLEN`/`MINID` on your `XADD`, no `XTRIM`): retention is set here, for everyone.
- **The stream is not storage.** Anything that must be kept (a chat message, an expense, a location history) must be saved by the service that owns it. Clients that reconnect reload over REST.
- **Trimming limits what can be read from the stream, not what is on disk.** Valkey stops returning a trimmed entry at once, but its append-only file (AOF) keeps the original `XADD` until Valkey next rewrites that file, and snapshots or backups keep whatever they captured. Don't treat the five minutes as a guarantee that data is erased.
- If Valkey is unreachable, the cleanup logs a warning and tries again 30 seconds later. Delivery is not affected.
- **`circleup:group-events` is not affected.** Its readers use consumer groups and catch up after downtime; group-service keeps its length in check.
- It runs only when `circleup.events.enabled` is `true` (the default), like the stream readers. The code is in `realtime/delivery/RealtimeStreamRetention.java`.

**Group-service events** are read from `circleup:group-events` (the stream group-service already uses):

| `type` | Fields | What happens |
|---|---|---|
| `GROUP_DELETED` | `groupId` | The group's notifications are deleted, and the others are told it is gone. The remembered memberships for that group are forgotten, so nobody can subscribe to it again. Nothing more is sent to its topic. |
| `MEMBER_REMOVED` | `groupId`, `userId`, `name`, `removedBy` | Published when someone leaves or is removed. That user's subscription to the group is ended, and every connection they have gets `GROUP_ACCESS_ENDED`, whether or not it was subscribed to the group. They and the others are notified. |
| `MEMBER_ADDED`, `GROUP_RENAMED`, `ROLE_CHANGED` | see group-service's `GroupEventPublisher` | The others are notified. |
| `CALL_STARTED`, `CALL_ENDED` | `groupId`, `userId`, `name` | Nothing here. chat-service writes them as lines in the chat. Ringing comes from call-service through `circleup:realtime-events`. |

---

## 5. If Valkey goes down

Open WebSockets stay open, and notifications are still saved and listed. The service logs `Could not read from Valkey, trying again in 5 seconds` and keeps retrying. Once Valkey is back, reading carries on from the last entry this instance read, so entries added in between aren't skipped. While it's down:

- new notifications aren't pushed live; they show up on the next `GET /notifications`
- a call signal is delivered only if both people are on the same instance

`/actuator/health` doesn't include Valkey on purpose. If it did, Docker would mark the service unhealthy during a Valkey outage, even though connected users are fine. It does include the database, because without it notifications can't be saved.

---

## 6. Running it

With everything else (from the repo root):

```bash
docker compose up -d --build notification-service
docker compose logs -f notification-service
```

On its own, outside Docker (Postgres, Valkey, group-service and Eureka should be reachable on localhost):

```bash
cd notification-service
DB_PASSWORD=... JWT_PUBLIC_KEY_PATH=../secrets/jwt-public.pem ./mvnw spring-boot:run
```

Tests (no Docker, Postgres, Valkey or group-service needed; they use an in-memory database, make their own throwaway RSA keys and fake group-service):

```bash
./mvnw test
```

### Settings

| Property | Default | Meaning |
|---|---|---|
| `server.port` | `8086` | REST and the WebSocket |
| `spring.grpc.server.port` | `9091` | gRPC from other services |
| `DB_PASSWORD` | (required) | Password for `notify_db` |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` | (empty: off) | Key pair for Web Push pop-ups |
| `VAPID_SUBJECT` | `mailto:admin@circleup.example` | Contact address given to the push servers |
| `JWT_PUBLIC_KEY_PATH` | (required) | The public key that checks login tokens (the same one group-service uses) |
| `spring.data.redis.host` / `.port` | `localhost` / `6379` | Valkey |
| `spring.grpc.client.channel.groups.target` | `static://localhost:9090` | group-service's gRPC address |
| `circleup.realtime.allowed-origins` | `http://localhost:3000,http://localhost:5173` | Which web pages may open a WebSocket. Add the real frontend address when it's deployed. |
| `circleup.realtime.membership-cache-ttl` | `60s` | How long a "yes, they're a member" answer is remembered |

---

## 7. Where things are in the code

| Package | What it does |
|---|---|
| `config` | Security (REST, gRPC, and letting the `/notification/ws` handshake through), the gRPC client for group-service |
| `controller` | `GET /notifications`, mark as read, and the gRPC endpoint other services call |
| `service` | Saves notifications for the right members, then pushes each one live |
| `push` | Web Push: sends pop-ups to browsers, even with CircleUp closed |
| `events` | Deletes a deleted group's notifications (reads `circleup:group-events` with a consumer group) |
| `model`, `repository`, `dto`, `exception` | The notifications table and what the API returns |
| `realtime` | `WebSocketConfiguration`: STOMP setup, heartbeats, destinations |
| `realtime/security` | Checks the token on CONNECT, decides who may subscribe to what, turns refusals into problem messages |
| `realtime/session` | Keeps track of open connections and closes them when their token expires |
| `realtime/membership` | Asks group-service whether someone is a member, and remembers the answer |
| `realtime/delivery` | Reads the Valkey streams and delivers to groups and users; publishes the live notification updates |
| `realtime/call` | Relays call signals through Valkey pub/sub |
| `realtime/error` | The JSON problem format, and sending problems to `/user/queue/errors` |

`circleup:group-events` is read twice, on purpose: `events/GroupEventListener` deletes rows once (a consumer group), and `realtime/delivery/GroupAccessListener` runs on every copy to end that copy's own subscriptions. `realtime/delivery/ValkeyStreamsConfiguration` explains why.
