package com.circleup.expense_service.group;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where group-service is and how long to wait for it.
 *
 * @param url            base URL of group-service, e.g. http://group-service:8082
 * @param connectTimeout how long to wait for the TCP connection
 * @param readTimeout    how long to wait for the response once connected
 */
@ConfigurationProperties("circleup.group-service")
public record GroupServiceProperties(String url, Duration connectTimeout, Duration readTimeout) {

    public GroupServiceProperties {
        Objects.requireNonNull(url, "circleup.group-service.url is required");
        Objects.requireNonNull(connectTimeout, "circleup.group-service.connect-timeout is required");
        Objects.requireNonNull(readTimeout, "circleup.group-service.read-timeout is required");
    }
}
