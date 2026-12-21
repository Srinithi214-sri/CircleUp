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

`docker compose down` stops everything and keeps the data. `docker compose down -v` also deletes the databases.

If you already ran CircleUp before the notification service was added, create its database once. PostgreSQL only runs `postgres/init` when it starts with no data:

```bash
docker compose up -d --wait postgres
docker compose exec postgres createdb -U circleup notify_db
```

### How the services are connected

`POST /users/login` returns a JWT signed with the private key. It contains the user's id in the `userId` claim. The group service checks the token with the public key and uses that id as the current user, so every `/groups` request needs the header `Authorization: Bearer <token>`.

The API gateway also checks the token, limits request rates, and handles CORS and request logs. See [api-gateway/README.md](api-gateway/README.md).

### gRPC between the services

The frontend uses REST through the gateway. The services call each other with gRPC, which is only reachable inside the Docker network.

| Server | Address | Methods | Contract |
|---|---|---|---|
| Group service | `group-service:9090` | `IsMember`, `GetMembers` | [group.proto](group-service/src/main/proto/group.proto) |
| Notification service | `notification-service:9091` | `SendNotification` | [notification.proto](notification-service/src/main/proto/notification.proto) |

To call one of them, copy its `.proto` file into your service's `src/main/proto`. If a contract changes, update every copy.

Every call must carry the user's token, like a REST request. `GrpcClientConfiguration` in the notification service shows how to send it. `SendNotification` uses the token to know who the sender is, and notifies the group's other members. Set a deadline on each call, and decide what your service does if the call fails: for example, an expense should still be saved when the notification service is down.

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
