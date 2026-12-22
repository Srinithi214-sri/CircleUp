# CircleUp

## Run everything with Docker

You need Docker Desktop running. The first time only, from the repository root (in Git Bash on Windows):

```bash
cp .env.example .env        # then open .env and choose a DB_PASSWORD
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
| Notification service | http://localhost:8086 |
| Eureka dashboard | http://localhost:8761 |
| PostgreSQL | `localhost:5432`, user `circleup`, databases `users_db`, `groups_db` and `notify_db` |
| Valkey (event bus) | `localhost:6379` |

`docker compose down` stops everything and keeps the data. `docker compose down -v` also deletes the databases.

If you already ran CircleUp before the notification service was added, create its database once. PostgreSQL only runs `postgres/init` when it starts with no data:

```bash
docker compose up -d --wait postgres
docker compose exec postgres createdb -U circleup notify_db
```

If you ran CircleUp before groups had roles and invite codes, the old `groups_db` tables no longer fit, so empty that database once. This deletes all groups:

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
| `ADMIN` | Edit it, see and renew the invite code, remove members (not other admins) |
| `OWNER` | Delete it, hand it over, change roles. Every group has exactly one owner, who cannot leave |

| Request | What it does |
|---|---|
| `POST /groups` | Create a group: you become its owner |
| `GET /groups?page=0&size=20` | Your groups, one page at a time (`size` at most 50) |
| `GET /groups/{id}` | One group with its members |
| `PATCH /groups/{id}` | Change `groupName` and/or `groupDescription` |
| `DELETE /groups/{id}` | Delete the group |
| `GET /groups/{id}/invite` | The invite code to share |
| `POST /groups/{id}/invite` | A new invite code; the old one stops working |
| `POST /groups/join` | Join with `{"inviteCode": "..."}` |
| `PATCH /groups/{id}/owner` | Hand the group over: `{"newOwnerId": "..."}` |
| `PATCH /groups/{id}/members/{userId}` | Change a role: `{"role": "ADMIN"}` or `MEMBER` |
| `DELETE /groups/{id}/members/{userId}` | Leave (your own id) or remove someone |

A group can have at most 50 members (`circleup.groups.max-members` in the group service's `application.properties`). Each service keeps its own rules like this one.

### Errors

Every service answers errors in the same format, [problem details](https://www.rfc-editor.org/rfc/rfc9457) (`Content-Type: application/problem+json`):

```json
{"type": "about:blank", "title": "Not Found", "status": 404, "detail": "Group not found: ..."}
```

When a request body is invalid, `errors` also says which fields are wrong, for example `"errors": {"groupName": "must not be blank"}`.

The API gateway also checks the token, limits request rates, and handles CORS and request logs. See [api-gateway/README.md](api-gateway/README.md).

### gRPC between the services

The frontend uses REST through the gateway. The services call each other with gRPC, which is only reachable inside the Docker network.

| Server | Address | Methods | Contract | Called by |
|---|---|---|---|---|
| Group service | `group-service:9090` | `IsMember`, `GetMembers` | [group.proto](group-service/src/main/proto/group.proto) | Notification service (`GetMembers`), event service (`IsMember`), expense service (`GetMembers`) |
| Notification service | `notification-service:9091` | `SendNotification` | [notification.proto](notification-service/src/main/proto/notification.proto) | Event service (new event), expense service (new expense) |

The event and expense services ask the group service before every request, so only a group's members can see or change its events, expenses and settlements (`403` for anyone else, `503` if the group service does not answer). For an expense, whoever paid and everyone sharing the cost must be members too, and for a settlement both people. Their lists therefore take the group: `GET /events?groupId=...`, `GET /api/expenses?groupId=...`, `GET /api/settlements?groupId=...`. After saving a new event or expense they notify the group's other members; if the notification service is down, the event or expense is still saved.

To call one of them, copy its `.proto` file into your service's `src/main/proto`. If a contract changes, update every copy.

Every call must carry the user's token, like a REST request. `GrpcClientConfiguration` in the notification service shows how to send it. `SendNotification` uses the token to know who the sender is, and notifies the group's other members. Set a deadline on each call, and decide what your service does if the call fails: for example, an expense should still be saved when the notification service is down.

### Events between the services

gRPC is for asking another service something and waiting for the answer. For "this happened" messages, a service publishes an event to a Valkey stream instead, and does not need to know who reads it. Every service that cares reads the stream and decides for itself what to do.

| Stream | Published by | Fields | Read by |
|---|---|---|---|
| `circleup:group-events` | Group service | `type` = `GROUP_DELETED`, `groupId` | Notification service: deletes the group's notifications. Event service: deletes its events and their RSVPs. Expense service: deletes its expenses and settlements |

The fields are a contract between services, like a `.proto` file. To react to group events in your service (for example, to delete a group's events or expenses), copy `events/GroupEventListener` and `events/GroupEventsConfiguration` from the notification service, add `spring-boot-starter-data-redis`, and use your own consumer group name. Valkey remembers what each consumer group has read, so a service that was down catches up when it starts again.

An event is lost if Valkey is down at the moment it is published. The group is still deleted; other services find out when they next ask the group service about it and get `NOT_FOUND`.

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
