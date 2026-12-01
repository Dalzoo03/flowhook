package dev.flowhook.experiments;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.common.utils.AppInfoParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Disposable synthetic lab: never uses FlowHook's application configuration. */
public final class KafkaOutboxLab {
    private static final String TOPIC = "orders-created";
    private static final TopicPartition PARTITION = new TopicPartition(TOPIC, 0);

    public static void main(String[] args) throws Exception {
        String bootstrap = required("KAFKA_LAB_BOOTSTRAP");
        String jdbc = required("KAFKA_LAB_JDBC_URL");
        if (!bootstrap.startsWith("127.0.0.1:") || !jdbc.startsWith("jdbc:postgresql://127.0.0.1:")) {
            throw new IllegalArgumentException("Lab requires isolated loopback services");
        }
        try (Connection db = DriverManager.getConnection(jdbc, "lab", required("KAFKA_LAB_JDBC_PASSWORD"))) {
            sql(db, "SET statement_timeout = '5s'");
            sql(db, "SET lock_timeout = '2s'");
            sql(db, "CREATE TABLE orders(id text PRIMARY KEY)");
            sql(db, "CREATE TABLE outbox(event_id text PRIMARY KEY, order_id text NOT NULL REFERENCES orders(id), published boolean NOT NULL DEFAULT false)");
            sql(db, "CREATE TABLE receipts(consumer_name text, event_id text, PRIMARY KEY(consumer_name,event_id))");
            sql(db, "CREATE TABLE business_effects(consumer_name text, event_id text, PRIMARY KEY(consumer_name,event_id))");
            db.setAutoCommit(false);
            boolean rolledBack = false;
            try {
                sql(db, "INSERT INTO orders VALUES ('rollback-order')");
                sql(db, "INSERT INTO outbox(event_id,order_id) VALUES ('bad-event','missing-order')");
                db.commit();
            } catch (SQLException expected) {
                require("23503".equals(expected.getSQLState()), "Expected actual FK violation");
                db.rollback();
                rolledBack = true;
            }
            require(rolledBack && count(db, "orders") == 0 && count(db, "outbox") == 0,
                    "Order and outbox must both roll back");
            db.commit();
            sql(db, "INSERT INTO orders VALUES ('order-1')");
            sql(db, "INSERT INTO outbox(event_id,order_id) VALUES ('event-1','order-1')");
            db.commit();
            require(count(db, "orders") == 1 && count(db, "outbox") == 1, "Atomic order/outbox insert");
            db.commit();

            try (Admin admin = Admin.create(Map.of("bootstrap.servers", bootstrap,
                    "default.api.timeout.ms", "15000", "request.timeout.ms", "10000"))) {
                admin.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1))).all().get(20, TimeUnit.SECONDS);
            }
            publish(db, bootstrap, false); // Failure injection: broker ack, process lost before DB mark.
            require(scalar(db, "SELECT count(*) FROM outbox WHERE NOT published") == 1, "Unmarked event remains retryable");
            db.commit();
            publish(db, bootstrap, true); // New producer: application-level resend survives producer idempotence.
            require(scalar(db, "SELECT count(*) FROM outbox WHERE published") == 1, "Retry marks outbox");
            db.commit();

            Batch beforeCrash = consume(db, bootstrap, "delivery", false);
            require(beforeCrash.records == 2 && beforeCrash.effects == 1 && beforeCrash.committedOffset == -1,
                    "Duplicate Kafka messages, one DB effect, no offset committed");
            Batch afterRestart = consume(db, bootstrap, "delivery", true);
            require(afterRestart.records == 2 && afterRestart.effects == 0 && afterRestart.committedOffset == 2,
                    "Restart re-reads records without double business effect");
            Batch aggregate = consume(db, bootstrap, "aggregate", true);
            require(aggregate.records == 2 && aggregate.effects == 1 && aggregate.committedOffset == 2,
                    "Independent group sees both records and applies its own effect");
            require(count(db, "business_effects") == 2 && count(db, "receipts") == 2,
                    "Exactly one durable effect per consumer/event");
            db.commit();
            String report = """
                    {
                      "recordedAt": "%s",
                      "javaVersion": "%s",
                      "kafkaClientVersion": "%s",
                      "postgresVersion": "%s",
                      "orderOutboxRollback": true,
                      "ordersCommitted": 1,
                      "outboxCommitted": 1,
                      "publisherAcknowledgedSends": 2,
                      "brokerOffsets": [0, 1],
                      "deliveryBeforeCrash": {"records": %d, "newBusinessEffects": %d, "committedOffset": %d},
                      "deliveryAfterRestart": {"records": %d, "newBusinessEffects": %d, "committedOffset": %d},
                      "aggregateGroup": {"records": %d, "newBusinessEffects": %d, "committedOffset": %d},
                      "totalDurableBusinessEffects": 2,
                      "failureInjection": "controlled omission of outbox mark and offset commit; consumer recreated",
                      "assertions": "PASS"
                    }
                    """.formatted(Instant.now(), System.getProperty("java.version"), AppInfoParser.getVersion(),
                    version(db), beforeCrash.records, beforeCrash.effects, beforeCrash.committedOffset,
                    afterRestart.records, afterRestart.effects, afterRestart.committedOffset,
                    aggregate.records, aggregate.effects, aggregate.committedOffset);
            Files.writeString(Path.of(required("KAFKA_LAB_REPORT_PATH")), report);
            System.out.println(report);
        }
    }

    private static void publish(Connection db, String bootstrap, boolean mark) throws Exception {
        String event;
        try (var statement = db.createStatement(); var rows = statement.executeQuery(
                "SELECT event_id FROM outbox WHERE NOT published ORDER BY event_id LIMIT 1")) {
            require(rows.next(), "Expected pending outbox row");
            event = rows.getString(1);
        }
        db.commit(); // Broker I/O is outside every DB transaction.
        db.setAutoCommit(true);
        Properties config = new Properties();
        config.put("bootstrap.servers", bootstrap);
        config.put("key.serializer", StringSerializer.class.getName());
        config.put("value.serializer", StringSerializer.class.getName());
        config.put("enable.idempotence", "true");
        config.put("acks", "all");
        config.put("max.block.ms", "15000");
        config.put("delivery.timeout.ms", "15000");
        config.put("request.timeout.ms", "10000");
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(config)) {
            var metadata = producer.send(new ProducerRecord<>(TOPIC, event, "order-1")).get(20, TimeUnit.SECONDS);
            require(metadata.partition() == 0 && metadata.offset() == (mark ? 1 : 0), "Actual duplicate offsets");
        }
        db.setAutoCommit(false);
        if (mark) {
            sql(db, "UPDATE outbox SET published=true WHERE event_id='event-1'");
            db.commit();
        }
    }

    private static Batch consume(Connection db, String bootstrap, String group, boolean commit) throws Exception {
        Properties config = new Properties();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        config.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        config.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, "15000");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "2");
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.subscribe(List.of(TOPIC));
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
            while (records.size() < 2 && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
            }
            require(records.size() == 2 && records.get(0).offset() == 0 && records.get(1).offset() == 1,
                    "Expected both retained records from offsets 0 and 1");
            int effects = 0;
            for (var record : records) {
                require("event-1".equals(record.key()) && "order-1".equals(record.value()), "Expected synthetic event");
                try {
                    int inserted;
                    try (var statement = db.prepareStatement(
                            "INSERT INTO receipts VALUES (?,?) ON CONFLICT DO NOTHING")) {
                        statement.setString(1, group);
                        statement.setString(2, record.key());
                        inserted = statement.executeUpdate();
                    }
                    if (inserted == 1) {
                        try (var statement = db.prepareStatement("INSERT INTO business_effects VALUES (?,?)")) {
                            statement.setString(1, group);
                            statement.setString(2, record.key());
                            statement.executeUpdate();
                        }
                        effects++;
                    }
                    db.commit();
                } catch (SQLException failure) {
                    db.rollback();
                    throw failure;
                }
            }
            if (commit) {
                consumer.commitSync(Map.of(PARTITION, new OffsetAndMetadata(2)), Duration.ofSeconds(15));
            }
            var offset = consumer.committed(Set.of(PARTITION)).get(PARTITION);
            return new Batch(records.size(), effects, offset == null ? -1 : offset.offset());
        }
    }

    private static long count(Connection db, String table) throws SQLException {
        return scalar(db, "SELECT count(*) FROM " + table);
    }

    private static long scalar(Connection db, String query) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(query)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static String version(Connection db) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery("SHOW server_version")) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static void sql(Connection db, String command) throws SQLException {
        try (var statement = db.createStatement()) {
            statement.execute(command);
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + name);
        return value;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private record Batch(int records, int effects, long committedOffset) {}
}
