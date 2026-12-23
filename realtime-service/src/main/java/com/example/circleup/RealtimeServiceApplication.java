package com.example.circleup;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

//Holds the browsers' WebSocket connections and pushes live updates to them.
//It keeps no data of its own: everything it delivers comes from the other services through Valkey.
@SpringBootApplication
public class RealtimeServiceApplication {

	public static void main(String[] args) {
		SpringApplication.run(RealtimeServiceApplication.class, args);
	}
}
