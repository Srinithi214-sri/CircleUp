package com.example.circleup.push;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebPushConfiguration {

    //Follows no redirects (Java's default), so a push server can't send us somewhere else
    @Bean
    public HttpClient webPushHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }
}
