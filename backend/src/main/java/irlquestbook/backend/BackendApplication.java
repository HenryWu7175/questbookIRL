package irlquestbook.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;

/** Independent API process. Launching the desktop never starts this service. */
@SpringBootApplication
public class BackendApplication {
    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("migrate")) {
            // A failed job must exit nonzero to stop the Cloud Run rollout.
            try (var context =
                    new SpringApplicationBuilder(Migration.class)
                            .web(WebApplicationType.NONE)
                            .profiles("migration")
                            .run()) {
                context.getBean(org.flywaydb.core.Flyway.class).validate();
            }
            return;
        }
        SpringApplication.run(BackendApplication.class, args);
    }

    /** Start auto-configuration without scanning the API controllers or security filters. */
    @org.springframework.context.annotation.Profile("migration")
    @Configuration
    @EnableAutoConfiguration
    static class Migration {}
}
