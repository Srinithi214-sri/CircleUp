# Service Registry

A Spring Boot service registry built with Netflix Eureka Server. It runs on port **8761** and provides the Eureka dashboard and registry endpoints for services on the CircleUp network.

## Requirements

- Java 21
- Docker and Docker Compose (for container deployment)
- The external Docker network `circleup-network` (for the supplied Compose configuration)

## Run locally

Start the registry with the Maven wrapper:

```bash
./mvnw spring-boot:run
```

Or build and run the application JAR:

```bash
./mvnw clean package
java -jar target/ServiceRegistry-0.0.1-SNAPSHOT.jar
```

Open the Eureka dashboard at [http://localhost:8761](http://localhost:8761).

The registry is configured not to register itself or fetch a registry, which is appropriate for a standalone Eureka server.

## Run with Docker Compose

Build the application and image, then start the Compose service:

```bash
./mvnw clean package
docker build -t eureka-server:latest .
docker network create circleup-network  # only if the network does not already exist
docker compose up -d
```

Compose publishes port **8761** and attaches the container to the external `circleup-network`. View logs with `docker compose logs -f eureka-server`; stop it with `docker compose down`.

## Register a client service

Configure a Spring Cloud Netflix Eureka client to use the registry URL reachable from that service. For containers on `circleup-network`, the registry host is `eureka-server`:

```properties
eureka.client.service-url.defaultZone=http://eureka-server:8761/eureka/
```

For a client running directly on the host, use `http://localhost:8761/eureka/` instead.

## Configuration

The defaults are in `src/main/resources/application.properties`:

| Setting | Default | Purpose |
| --- | --- | --- |
| `spring.application.name` | `ServiceRegistry` | Application name |
| `server.port` | `8761` | HTTP and dashboard port |
| `eureka.client.register-with-eureka` | `false` | Prevents the server registering itself |
| `eureka.client.fetch-registry` | `false` | Prevents the server fetching a registry |

Spring Boot configuration can override these values through command-line arguments or environment variables.
