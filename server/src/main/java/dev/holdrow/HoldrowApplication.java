package dev.holdrow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class HoldrowApplication {

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("migrate")) {
            Migration.run(System.getenv());
            return;
        }
        SpringApplication.run(HoldrowApplication.class, args);
    }
}
