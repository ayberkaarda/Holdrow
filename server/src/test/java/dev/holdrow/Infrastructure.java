package dev.holdrow;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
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
                // Test classes with other settings keep their applications, each with a pool of its own.
                .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=400")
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

    private static volatile boolean redisIsStarted;

    /** Started by the first test that needs it. */
    static final class Redis {
        @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
        static final GenericContainer<?> CONTAINER =
                new GenericContainer<>("redis:8.6.10-alpine").withExposedPorts(6379);

        static {
            CONTAINER.start();
            redisIsStarted = true;
        }

        private Redis() {}

        static String url() {
            return "redis://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(6379);
        }

        static String command(String... words) {
            try {
                String[] all =
                        Stream.concat(Stream.of("redis-cli"), Stream.of(words)).toArray(String[]::new);
                return CONTAINER.execInContainer(all).getStdout().strip();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** For what the service itself may not do. */
    public static JdbcClient admin() {
        return JdbcClient.create(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), "postgres", "superuser"));
    }

    /** For who keeps a transaction open. */
    public static Connection connection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), "postgres", "superuser");
    }

    /** As if the time of a hold had passed. Locks in the same order as the service: purchase, hold, seats. */
    static void endHold(String hold) {
        admin().sql("""
                        set session_replication_role = replica;
                        update purchase set pay_by = now() - interval '1 second',
                               next_attempt_at = least(next_attempt_at, now()) where hold_id = '%1$s' and state = 'PAYING';
                        update seat_hold set created_at = now() - interval '1 hour', expires_at = now() - interval '1 second'
                         where id = '%1$s';
                        update event_seat set held_until = now() - interval '1 second'
                         where hold_id = '%1$s' and state = 'HELD'
                        """.formatted(hold)).update();
        if (redisIsStarted) {
            // The claims there would have ended at the same time.
            Redis.command("flushall");
        }
    }

    @Bean
    DynamicPropertyRegistrar databaseProperties() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", () -> "holdrow_app");
            registry.add("spring.datasource.password", () -> "app");
            registry.add("holdrow.identity.keys", TestIssuer::keys);
            registry.add("holdrow.identity.issuer", () -> TestIssuer.ISSUER);
            registry.add("holdrow.payments.url", FakeProvider::url);
            registry.add("holdrow.payments.secret", () -> FakeProvider.SECRET);
            registry.add("holdrow.payments.timeout", () -> "1s");
            registry.add("holdrow.checkout.interval", () -> "100ms");
            registry.add("holdrow.checkout.lease", () -> "3s");
            registry.add("holdrow.checkout.first-retry", () -> "50ms");
            registry.add("holdrow.checkout.longest-retry", () -> "400ms");
            // Tests decide themselves when these run.
            registry.add("holdrow.holds.expiry-interval", () -> "1d");
            registry.add("holdrow.events.interval", () -> "1d");
        };
    }
}
