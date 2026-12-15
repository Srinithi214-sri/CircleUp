# CircleUp

A group-first friends app for web and mobile. Friends create a group and do everything together in one place: share live location and photos, split expenses, make group calls and plan events. A separate admin portal lets an operator set the rules groups must follow, and changes take effect without a new release.

> **Status:** design phase. This README describes the planned system. Folder names and commands below are the intended layout; update them as the code is created.

## Features

| Feature | What it does |
|---|---|
| Groups | Create a group, invite by link, phone or email, accept or decline, remove members, transfer ownership, leave |
| Location sharing | Live location for a set time, or a one-time pin; members shown on a map; stop at any time |
| Images | Upload and share photos, shared album, thumbnails, download |
| Expense splitting | Split equally, by amount or by percentage; who owes whom; simplified debts; mark as settled |
| Calls | Group audio and video calls with join, leave, mute and a ringing notification |
| Events | Time and place, RSVP (yes, no, maybe), reminders, start a call or notify everyone |
| Admin portal | Group size, age range, feature on/off, image and call limits, users, groups and reports |

## Users

- **Member:** uses the app on web or mobile.
- **Group owner:** creates the group, invites members and manages it.
- **Admin:** sets platform-wide rules and handles reports.

### Microservices

| Service | Main functionality | Data storage |
|---|---|---|
| Auth | Registration, login, JWT | auth_db |
| Rules | Platform rules and limits | rules_db + Redis cache |
| Group | Groups and memberships | group_db |
| Expense | Expense splitting and settlements | expense_db |
| Media | Images and albums | media_db + MinIO |
| Location | Live location sharing | Redis TTL keys |
| Event | Events and RSVP | event_db |
| Call | Call sessions (LiveKit rooms and tokens) | call_db |
| Notification | Notifications and delivery | notify_db |
| Realtime | WebSocket + STOMP hub for live updates | Redis |

### How the parts work together

- **Gateway:** APISIX ends TLS, checks the JWT, applies rate limits and converts REST requests to gRPC.
- **Security:** services verify the JWT themselves, so they do not call Auth on every request.
- **Service to service:** gRPC with shared Protobuf contracts. Events go through Redis Streams.
- **Rules:** the Rules service publishes a change event and other services refresh their cached rules, so an admin change applies without a release. Age and group-size rules are always enforced by the server.
- **Live updates:** the Realtime service pushes location, ringing and rule updates to the apps over WebSocket + STOMP.
- **Calls:** audio and video go directly between the apps and LiveKit. The Call service only creates rooms and tokens.
- **Money:** store amounts as whole cents (never floating point) so totals add up exactly.

## Technology stack

| Layer | Technology |
|---|---|
| Web and admin portal | React |
| Mobile | React Native (Android, iOS) |
| Gateway | Apache APISIX, TLS |
| Backend | Java 21, Spring Boot, Maven |
| Security | Spring Security + JWT |
| Service communication | gRPC + Protobuf |
| Data access | Spring Data JPA, Flyway migrations |
| Database | PostgreSQL (one per service) |
| Cache and messaging | Redis, Redis Streams |
| Real-time | WebSocket + STOMP |
| Calls | LiveKit |
| File storage | MinIO (S3-compatible) |
| Deployment | Docker, Docker Compose, Alpine Linux (eclipse-temurin:21-jre-alpine) |
| CI/CD | GitHub Actions |
| Testing | JUnit, Mockito, Testcontainers |
| API docs | Swagger UI + OpenAPI (Springdoc, protoc-gen-openapiv2) |
| Monitoring | Actuator, Micrometer, Prometheus, Grafana |

## Planned repository layout

```
circleup/
  services/
    auth/  rules/  group/  expense/  media/
    location/  event/  call/  notification/  realtime/
  proto/            shared .proto files (gRPC contracts and REST mappings)
  gateway/          APISIX configuration
  web/              React web app and admin portal
  mobile/           React Native app
  infra/            Docker Compose files, monitoring config
  docs/             architecture diagram, requirements, API docs
  .github/workflows/  CI/CD pipelines
```

## Getting started (planned)

**Prerequisites:** Docker and Docker Compose, Java 21, Maven, Node.js (for web and mobile).

```bash
# 1. Clone
git clone <repository-url> circleup
cd circleup

# 2. Create your local settings (never commit real secrets)
cp .env.example .env

# 3. Start the whole system
docker compose up --build
```

Once running, the planned addresses are:

| What | Address |
|---|---|
| API through the gateway | `https://localhost` (APISIX) |
| Swagger UI | to be set when the docs page is built |
| Grafana dashboards | to be set in the Compose file |

Replace these with the real ports when the Compose file exists.

## API documentation

CircleUp services speak gRPC internally, so the public REST docs are generated from the `.proto` files:

1. Add REST mappings (`google.api.http` annotations) to each `.proto` file. APISIX uses the same mappings to convert REST to gRPC.
2. Generate one OpenAPI file with `protoc-gen-openapiv2`.
3. Serve that file with Swagger UI as one page for the whole API.

Any service that also has REST endpoints (such as admin or health routes) uses Springdoc OpenAPI, which serves `/v3/api-docs` and `/swagger-ui.html`.

## Targets

| Area | Target |
|---|---|
| Group join or invite | Takes effect in under 2 seconds |
| Live location update | p95 under 3 seconds |
| Call connection | Under 5 seconds on typical networks |
| Call size | At least 8 participants, stable audio |
| Expense totals | Exact to the cent |
| Image upload | 10 MB in under 5 seconds on 4G |
| Rules | Enforced by the server every time |
| Load | 5,000 concurrent users, 500 active calls |

## Security notes

- Keep passwords and API keys in environment variables or a secrets store, never in code or Docker images.
- Do not expose Swagger UI on a public production server without login.
- A removed member must immediately lose access to location, photos and calls.

## Deliverables

1. Requirements pack: user stories, rules catalog, traceability matrix
2. Architecture document with decision records and a threat model
3. Working web app, mobile app and admin portal, all deployed
4. Automated tests, load-test report and security test report
5. Dashboards, runbooks and a restore drill
6. Live demo: create a group, share location and photos, split an expense, start a call, set up an event, and show the admin changing a rule that takes effect immediately.
