package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.holdrow.Api.Client;
import dev.holdrow.purchases.PurchaseEvents;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@Import(PurchaseEventsTest.Broker.class)
class PurchaseEventsTest {

    private static final KafkaContainer KAFKA = kafka();

    @Autowired
    Api api;

    @Autowired
    PurchaseEvents events;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @SuppressWarnings("resource") // Stopped by Testcontainers when the JVM exits.
    private static KafkaContainer kafka() {
        Infrastructure.database();
        KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");
        kafka.start();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(PurchaseEvents.TOPIC, 3, (short) 1)))
                    .all()
                    .toCompletionStage()
                    .toCompletableFuture()
                    .join();
        }
        return kafka;
    }

    @Test
    void othersHearEveryStepInOrder() {
        Client anna = api.customer("anna " + UUID.randomUUID());
        String event = api.onSale(1);
        String id = buy(anna, event, "A2", "A1");
        anna.post("/v1/purchases/" + id + "/cancel", null).expect(200);
        settled(anna, id);
        events.publish();
        List<JsonNode> heard = heard(id);
        assertThat(heard.stream().map(e -> e.path("state").asString()))
                .containsExactly("PAYING", "CONFIRMED", "REFUNDING", "REFUNDED");
        assertThat(heard.stream().map(e -> e.path("position").asInt())).containsExactly(1, 2, 3, 4);
        JsonNode bought = heard.get(1);
        assertThat(bought.path("customer").asString()).startsWith("anna ");
        assertThat(bought.path("eventId").asString()).isEqualTo(event);
        assertThat(bought.path("seats").toString()).isEqualTo("[\"A1\",\"A2\"]");
        assertThat(bought.path("totalMinor").asLong()).isEqualTo(19_200);
        assertThat(heard.get(2).path("reason").asString()).isEqualTo("CANCELLED_BY_CUSTOMER");
        events.publish();
        assertThat(heard(id)).hasSize(4);
    }

    /** Every instance of the service tries at the same time. */
    @Test
    void severalInstancesDoNotRepeatEachOther() throws Exception {
        Client anna = api.customer();
        String id = buy(anna, api.onSale(1), "A1");
        Callable<Boolean> instance = () -> {
            events.publish();
            return true;
        };
        Parallel.run(Stream.generate(() -> instance).limit(8).toList());
        events.publish();
        assertThat(heard(id)).hasSize(2);
    }

    @Test
    void withoutKafkaPeopleStillBuyAndTheNewsWaits() {
        Client anna = api.customer();
        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(KAFKA.getContainerId()).exec();
        String id;
        try {
            id = buy(anna, api.onSale(1), "A1");
            events.publish();
            assertThat(unpublished(id)).isEqualTo(2);
        } finally {
            docker.unpauseContainerCmd(KAFKA.getContainerId()).exec();
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            events.publish();
            return unpublished(id) == 0;
        });
        // Maybe twice, because Kafka may have got what it could not answer. Then the numbers say so.
        assertThat(heard(id).stream().map(e -> e.path("position").asInt()).distinct())
                .containsExactly(1, 2);
    }

    private int unpublished(String purchase) {
        return jdbc.sql("select count(*) from purchase_step where purchase_id = :id::uuid and published_at is null")
                .param("id", purchase)
                .query(Integer.class)
                .single();
    }

    private String buy(Client customer, String event, String... seats) {
        String hold = customer.hold(event, seats).expect(201).text("id");
        String id = customer.pay(hold, "ok").expect(202).text("id");
        settled(customer, id);
        return id;
    }

    private static void settled(Client customer, String purchase) {
        await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> customer.get("/v1/purchases/" + purchase).text("state"),
                        List.of("CONFIRMED", "REFUNDED")::contains);
    }

    /** Everything in the topic about this purchase. */
    private List<JsonNode> heard(String purchase) {
        List<JsonNode> heard = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(
                Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringDeserializer(),
                new StringDeserializer())) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (PartitionInfo partition : consumer.partitionsFor(PurchaseEvents.TOPIC)) {
                partitions.add(new TopicPartition(partition.topic(), partition.partition()));
            }
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))) {
                for (ConsumerRecord<String, String> one : consumer.poll(Duration.ofMillis(200))) {
                    if (one.key().equals(purchase)) {
                        heard.add(json.readTree(one.value()));
                    }
                }
            }
        }
        return heard;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Broker {
        @Bean
        DynamicPropertyRegistrar kafkaProperties() {
            return registry -> registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        }
    }
}
