package com.mnjlabs.auditsim;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AuditSimulatorApplication {

    public static void main(String[] args) {
        SpringApplication.run(AuditSimulatorApplication.class, args);
    }
}
