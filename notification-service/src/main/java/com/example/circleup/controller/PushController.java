package com.example.circleup.controller;

import java.util.Collections;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.dto.PushEndpointRequest;
import com.example.circleup.dto.PushSubscriptionRequest;
import com.example.circleup.push.WebPushService;

import jakarta.validation.Valid;

//Turning pop-ups on and off for one browser
@RestController
@RequestMapping("/notifications/push")
public class PushController {

    private final WebPushService webPushService;

    public PushController(WebPushService webPushService) {
        this.webPushService = webPushService;
    }

    //singletonMap, because Map.of refuses the null that means "not set up on this server"
    @GetMapping("/public-key")
    public Map<String, String> publicKey() {
        return Collections.singletonMap("publicKey", webPushService.publicKey());
    }

    @PutMapping("/subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void subscribe(@Valid @RequestBody PushSubscriptionRequest request) {
        webPushService.subscribe(CurrentUser.id(), request);
    }

    @DeleteMapping("/subscription")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unsubscribe(@Valid @RequestBody PushEndpointRequest request) {
        webPushService.unsubscribe(CurrentUser.id(), request.endpoint());
    }
}
