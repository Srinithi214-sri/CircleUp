package com.example.circleup.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

//Turns on @Scheduled (OutboxRelay and InviteCleanup)
@Configuration
@EnableScheduling
public class SchedulingConfiguration {
}
