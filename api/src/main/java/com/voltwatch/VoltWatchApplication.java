package com.voltwatch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class VoltWatchApplication {

    public static void main(String[] args) {
        SpringApplication.run(VoltWatchApplication.class, args);
    }
}
