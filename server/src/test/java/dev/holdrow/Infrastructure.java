package dev.holdrow;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Containers shared by all tests of the build. The roles come from the same script that production uses. */
@TestConfiguration(proxyBeanMethods = false)
public class Infrastructure {

    public static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse("postgres:18.7-alpine");

    private static final PostgreSQLContainer POSTGRES = postgres();

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    static PostgreSQLContainer postgres() {
        connectToDocker();
        PostgreSQLContainer postgres = new PostgreSQLContainer(POSTGRES_IMAGE)
                .withDatabaseName("holdrow")
                .withUsername("postgres")
                .withPassword("superuser")
                .withEnv("HOLDROW_DB_OWNER_PASSWORD", "owner")
                .withEnv("HOLDROW_DB_APP_PASSWORD", "app")
                .withCopyFileToContainer(
                        MountableFile.forHostPath(Path.of("..", "scripts", "db", "init-roles.sh"), 0755),
                        "/docker-entrypoint-initdb.d/10-init-roles.sh");
        postgres.start();
        Migration.run(owner(postgres));
        return postgres;
    }

    /**
     * Test processes start at the same moment, and on Windows the pipe of the Docker engine refuses a connection while
     * it is busy with another one. Testcontainers does not try again, so the processes take turns.
     */
    private static void connectToDocker() {
        Path lock = Path.of("build", "docker-connection.lock");
        try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock turn = channel.lock()) {
            assert turn.isValid();
            DockerClientFactory.instance().client();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> owner(PostgreSQLContainer postgres) {
        return Map.of(
                "HOLDROW_DB_URL", postgres.getJdbcUrl(),
                "HOLDROW_DB_OWNER", "holdrow_owner",
                "HOLDROW_DB_OWNER_PASSWORD", "owner");
    }

    public static PostgreSQLContainer database() {
        return POSTGRES;
    }

    /** For what the service itself may not do. */
    public static JdbcClient admin() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser"));
    }

    @Bean
    DynamicPropertyRegistrar databaseProperties() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "holdrow_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", TestIssuer::keys);
            registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> TestIssuer.ISSUER);
        };
    }
}
