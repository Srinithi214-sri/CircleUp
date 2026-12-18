# CircleUp – Authentication Service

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
| `JWT_SECRET_BASE64` | Base64-encoded secret used for JWT signing |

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
- Dockerization of the authentication service.
- Additional security enhancements.
- Integration with other CircleUp microservices.
