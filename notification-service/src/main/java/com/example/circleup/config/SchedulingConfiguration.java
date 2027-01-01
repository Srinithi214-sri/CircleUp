package com.example.circleup.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

//Turns on @Scheduled: retrying events, trimming the realtime stream, and the nightly clean-up
@Configuration
@EnableScheduling
public class SchedulingConfiguration {
}
