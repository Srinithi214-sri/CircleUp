# CircleUp

## Run everything with Docker

You need Docker Desktop running. The first time only, from the repository root (in Git Bash on Windows):

```bash
cp .env.example .env        # then open .env and choose a DB_PASSWORD; the rest can stay as it is
mkdir -p secrets
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out secrets/jwt-private.pem
openssl pkey -in secrets/jwt-private.pem -pubout -out secrets/jwt-public.pem
```

Then start everything:

```bash
docker compose up --build -d
```

| What | Address |
|---|---|
| API gateway (use this one) | http://localhost:9080 |
| Authentication service | http://localhost:8081 |
| Group service | http://localhost:8082 (Swagger: `/swagger-ui.html`) |
| Notification service | http://localhost:8086, and live updates at ws://localhost:8086/notification/ws (STOMP; see `notification-service/README.md`) |
| Call service | http://localhost:8088 (voice and video calls; needs the `LIVEKIT_` values in `.env`) |
| Expense service | http://localhost:8083 (Swagger: `/swagger-ui.html`) |
| Event service | http://localhost:8084 |
| Eureka dashboard | http://localhost:8761 |
| PostgreSQL | `localhost:5432`, user `circleup`, databases `users_db`, `groups_db`, `expenses_db`, `events_db`, `notify_db`, `media_db`, `chats_db` and `calls_db` |
| Valkey (event bus) | `localhost:6379` |

`docker compose down` stops everything and keeps the data. `docker compose down -v` also deletes the databases.

If you already ran CircleUp before the notification service was added, create its database once. PostgreSQL only runs `postgres/init` when it starts with no data:

```bash
docker compose up -d --wait postgres
docker compose exec postgres createdb -U circleup notify_db
```

Do the same if you ran CircleUp before call history was added. Without `calls_db`, the call service keeps restarting:

```bash
docker compose up -d --wait postgres
docker compose exec postgres createdb -U circleup calls_db
```

If you ran CircleUp before groups had roles, the old `groups_db` tables no longer fit, so empty that database once. This deletes all groups:

```bash
docker compose stop group-service
docker compose exec postgres dropdb -U circleup groups_db
docker compose exec postgres createdb -U circleup groups_db
docker compose up --build -d
```

### How the services are connected

`POST /users/login` returns a JWT signed with the private key. It contains the user's id in the `userId` claim and their name in `name`. The other services check the token with the public key and use that id as the current user, so every `/groups` request needs the header `Authorization: Bearer <token>`.

### Groups

Only members can see a group: to anyone else it gives `404`. Each member has a role, and each role can also do what the roles above it can:

| Role | Can |
|---|---|
| `MEMBER` | See the group, leave it |
| `ADMIN` | Edit it, invite people, remove members (not other admins) |
| `OWNER` | Delete it, hand it over, change roles. Every group has exactly one owner, who cannot leave |

| Request | What it does |
|---|---|
| `POST /groups` | Create a group: you become its owner |
| `GET /groups?page=0&size=20` | Your groups, one page at a time (`size` at most 50) |
| `GET /groups/{id}` | One group with its members |
| `PATCH /groups/{id}` | Change `groupName` and/or `groupDescription` |
| `DELETE /groups/{id}` | Delete the group |
| `POST /groups/{id}/invites` | Invite one person: `{"email": "..."}` or `{"phone": "+91..."}` (see below) |
| `GET /groups/{id}/invites` | Invites nobody has used yet |
| `DELETE /groups/{id}/invites/{inviteId}` | Cancel an invite: its link stops working |
| `POST /groups/invites/{token}/accept` | Join with a personal invite link |
| `PATCH /groups/{id}/owner` | Hand the group over: `{"newOwnerId": "..."}` |
| `PATCH /groups/{id}/members/{userId}` | Change a role: `{"role": "ADMIN"}` or `MEMBER` |
| `DELETE /groups/{id}/members/{userId}` | Leave (your own id) or remove someone |

A group can have at most 50 members (`circleup.groups.max-members` in the group service's `application.properties`). Each service keeps its own rules like this one.

#### Personal invites

The owner and admins can invite one person at a time. Each invite is a link to `<FRONTEND_URL>/invite/<token>` that works once and lasts 7 days. Inviting the same address or number again replaces the old link. The database keeps only a SHA-256 hash of the token, so a copy of `groups_db` cannot be used to join.

| Invite by | Who sends the link | Who can use it |
|---|---|---|
| Email | group-service emails it from your Gmail account; the inviter never sees the link | Only the account logged in with that email address |
| Phone | The answer carries the link; the app opens the inviter's WhatsApp or Messages with it | The first person to open it |

Email invites need a Gmail account in `.env`: `MAIL_USERNAME` (the address) and `MAIL_APP_PASSWORD`, a 16-letter [app password](https://myaccount.google.com/apppasswords), not your normal password (it needs 2-Step Verification turned on). Without them, email invites answer `503` and phone invites still work. When a link can't be used, the error's `reason` says why: `NOT_FOUND` (`404`), `USED` or `EXPIRED` (`410`), or `WRONG_ACCOUNT` (`403`, with `sentTo`, the address it was for, partly hidden). To stop spam, one person can send 50 invite emails a day and one address can get 5; after that the answer is `429` (`circleup.invites.*` in group-service).

### Calls

LiveKit carries the voice and video; call-service decides who may join and keeps every call in `calls_db`. There are two kinds:

| | Who can start it | Who can join | When it ends |
|---|---|---|---|
| A circle's call | Any member | Any member | When everyone has left |
| An event's call | The event's creator | Members who answered `YES`, and the creator | When the host ends it or everyone has left |

A circle, and an event, has at most one call at a time. When a call ends, its LiveKit room is closed, which disconnects anyone still in it. Someone who leaves the circle, or is removed from it, is also taken out of its calls.

| Request | What it does |
|---|---|
| `POST /calls/{groupId}/join` | Start or join the circle's call |
| `POST /api/events/{eventId}/calls` | Start or join the event's call |
| `POST /api/calls/{callId}/join` | Join a call that is going on |
| `POST /api/calls/{callId}/leave` | Leave it |
| `POST /api/calls/{callId}/end` | End an event's call for everyone (host only) |
| `GET /api/calls/active?groupId=` | Calls you can join now, in one circle or in all of yours |
| `GET /api/calls/history?page=0&size=20` | Your past and current calls (`size` at most 50) |

**Webhooks (for a server on the internet):** call-service asks LiveKit every 3 seconds who is in each call. LiveKit can also report changes itself: in LiveKit Cloud, under Settings > Webhooks, add `https://<your gateway>/calls/livekit/webhook`, signed with the API key from your `.env`. Then set `CALL_CHECK_INTERVAL_MS=30000`, so it only asks now and then in case a message was missed. On your own computer LiveKit cannot reach you, and the 3 seconds are fine.

### Errors

Every service answers errors in the same format, [problem details](https://www.rfc-editor.org/rfc/rfc9457) (`Content-Type: application/problem+json`):

```json
{"type": "about:blank", "title": "Not Found", "status": 404, "detail": "Group not found: ..."}
```

When a request body is invalid, `errors` also says which fields are wrong, for example `"errors": {"groupName": "must not be blank"}`.

The API gateway also checks the token, limits request rates, and handles CORS and request logs. See [api-gateway/README.md](api-gateway/README.md).

### gRPC between the services

The frontend uses REST through the gateway. The services call each other with gRPC, which is only reachable inside the Docker network.

| Server | Address | Methods | Contract |
|---|---|---|---|
| Group service | `group-service:9090` | `IsMember`, `GetMembers` | [group.proto](group-service/src/main/proto/group.proto) |
| Notification service | `notification-service:9091` | `SendNotification`, `ExpenseCreated`, `PaymentCompleted` | [notification.proto](notification-service/src/main/proto/notification.proto) |

To call one of them, copy its `.proto` file into your service's `src/main/proto`. If a contract changes, update every copy.

Every call must carry the user's token, like a REST request. `service/GroupClient` in the notification service shows how to send it. `SendNotification` uses the token to know who the sender is, and notifies the group's other members. Set a deadline on each call, and decide what your service does if the call fails: for example, an expense should still be saved when the notification service is down.

### Events between the services

gRPC is for asking another service something and waiting for the answer. For "this happened" messages, a service publishes an event to a Valkey stream instead, and does not need to know who reads it. Every service that cares reads the stream and decides for itself what to do.

| Stream | Published by | Fields | Read by |
|---|---|---|---|
| `circleup:group-events` | Group service | `type` = `MEMBER_ADDED`, `GROUP_RENAMED` or `ROLE_CHANGED`; the fields are listed in group-service's `GroupEventPublisher` | Notification service: notifies the other members. It does this for the two types below too |
| `circleup:group-events` | Group service | `type` = `GROUP_DELETED`, `groupId` | Notification service: deletes the group's notifications, and stops live updates for that group |
| `circleup:group-events` | Group service | `type` = `MEMBER_REMOVED`, `groupId`, `userId` (someone left or was removed) | Notification service: stops that user's live updates for the group, and tells their open pages, which take the group off their list |
| `circleup:realtime-events` | Any service (chat, expense, notification, ...) | `type`, `target` = `group:<id>` or `user:<id>`, `payload` (JSON) | Notification service: pushes it to the browsers over WebSocket. See [notification-service/README.md](notification-service/README.md) |

The fields are a contract between services, like a `.proto` file. To react to group events in your service (for example, to delete a group's events or expenses), copy `events/GroupEventListener` and `events/GroupEventsConfiguration` from the notification service, add `spring-boot-starter-data-redis`, and use your own consumer group name. Valkey remembers what each consumer group has read, so a service that was down catches up when it starts again.

The group service never loses an event when Valkey is down: it saves the event in its own database together with the change (an *outbox*), and sends it once Valkey is back. So an event can arrive a little late, and in rare cases twice. Each one has a `messageId`; if handling an event twice would do harm, remember the ids you have handled.

# Authentication Service

The Authentication Service is a Spring Boot microservice responsible for handling user authentication in the CircleUp application.

## Features Implemented

- User registration.
- User login.
- Password encryption using BCrypt.
- User details management through Spring Data JPA.
- Authentication using Spring Security.
- JWT generation for authenticated users.
- JWT-based authentication support.
- Input validation using Jakarta Bean Validation.
- Centralized exception handling.

## Technologies Used

- Java 21
- Spring Boot
- Spring Security
- Spring Data JPA
- PostgreSQL
- JSON Web Tokens (JWT)
- Maven

## Current Scope

This implementation currently focuses on **user authentication**.

The following authorization features have not been implemented yet:

- Role-based authorization.
- Endpoint-level access control based on user roles.
- Permission-based authorization.
- Fine-grained access control.

These features will be addressed in a future implementation.

## Configuration

The service requires the following environment variables:

| Variable | Purpose |
|---|---|
| `DB_PASSWORD` | PostgreSQL database password |
| `JWT_PRIVATE_KEY_PATH` | Path to the RSA private key (PEM) used to sign JWTs |
| `JWT_PUBLIC_KEY_PATH` | Path to the matching public key (PEM) |

Configure these variables in your local development environment before running the application.

## Running Locally

1. Make sure PostgreSQL is running.
2. Configure the required environment variables.
3. Navigate to the authentication service directory:

```bash
cd authentication-service
```

4. Run the application:

```bash
./mvnw spring-boot:run
```

On Windows:

```bash
mvnw.cmd spring-boot:run
```

## Project Structure

```text
authentication-service/
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   └── com/example/
│   │   │       ├── config/
│   │   │       ├── controller/
│   │   │       ├── dto/
│   │   │       ├── exception/
│   │   │       ├── model/
│   │   │       ├── repository/
│   │   │       ├── security/
│   │   │       └── service/
│   │   └── resources/
│   │       └── application.properties/
│   └── test/
├── pom.xml
└── mvnw
```

## Future Enhancements

- Role-based authorization.
- Additional security enhancements.
- Integration with other CircleUp microservices.
