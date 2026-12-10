package dev.flowforge;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FlowForgeApplication {
    public static void main(String[] args) {
        SpringApplication.run(FlowForgeApplication.class, args);
    }
}
