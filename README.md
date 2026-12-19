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
| Eureka dashboard | http://localhost:8761 |
| PostgreSQL | `localhost:5432`, user `circleup`, databases `users_db` and `groups_db` |

`docker compose down` stops everything and keeps the data. `docker compose down -v` also deletes the databases.

### How the services are connected

`POST /users/login` returns a JWT signed with the private key. It contains the user's id in the `userId` claim. The group service checks the token with the public key and uses that id as the current user, so every `/groups` request needs the header `Authorization: Bearer <token>`.

The API gateway also checks the token, limits request rates, and handles CORS and request logs. See [api-gateway/README.md](api-gateway/README.md).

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
