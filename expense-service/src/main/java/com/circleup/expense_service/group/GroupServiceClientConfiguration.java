package com.circleup.expense_service.group;

import java.net.http.HttpClient;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

// The HTTP client used to talk to group-service. Built here rather than from a Boot-provided
// RestClient.Builder, because that builder needs a module this service does not depend on.
@Configuration
@EnableConfigurationProperties(GroupServiceProperties.class)
public class GroupServiceClientConfiguration {

    @Bean
    public GroupClient groupClient(GroupServiceProperties properties) {
        return new GroupClient(restClient(properties));
    }

    static RestClient restClient(GroupServiceProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                // Plain HTTP/1.1: the JDK client otherwise tries an h2c upgrade on every request
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());

        return RestClient.builder()
                .baseUrl(properties.url())
                .requestFactory(requestFactory)
                .build();
    }
}
