package dev.holdrow;

import java.util.Map;
import org.flywaydb.core.Flyway;

/** Runs as a process of its own, so that the service never holds the password of the owner of the schema. */
final class Migration {

    private Migration() {}

    /** Brings the schema up to date. */
    static void run(Map<String, String> environment) {
        Flyway.configure()
                .dataSource(
                        environment.getOrDefault("HOLDROW_DB_URL", ""),
                        environment.getOrDefault("HOLDROW_DB_OWNER", ""),
                        environment.getOrDefault("HOLDROW_DB_OWNER_PASSWORD", ""))
                .placeholders(Map.of("app_role", "holdrow_app"))
                .load()
                .migrate();
    }
}
