package com.sovereignrescue.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(RescueProperties.class)
public class RescueApplication {
    public static void main(String[] args) {
        SpringApplication.run(RescueApplication.class, args);
    }
}
