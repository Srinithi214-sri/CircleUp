package com.circleup.expense_service;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * A throwaway PostgreSQL (same image as docker-compose) for tests that need a real database.
 * The application's datasource is pointed at it, so these tests never touch the shared
 * expenses_db, and Flyway V1 + V2 run only inside this container.
 *
 * <p>Tests using it are skipped (not run against anything else) when Docker is not available;
 * see {@link #dockerAvailable()}.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"));
    }

    /** For {@code @EnabledIf}: run database tests only when a Docker daemon is reachable. */
    public static boolean dockerAvailable() {
        return DockerClientFactory.instance().isDockerAvailable();
    }
}
