package dev.flowhook.signing;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class SigningKeyMigrationTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");

    @Test void preservesLegacyDataAndEnforcesKeyOwnershipAndStorage() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target("8").load().migrate();
        try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO endpoints(project_id,name,url,event_type) VALUES(1,'old','https://old.example.com','demo'),(1,'other','https://other.example.com','demo')");
            sql.executeUpdate("INSERT INTO events(project_id,event_id,type,data) VALUES(1,'original','demo','{\"x\":1}')");
            sql.executeUpdate("INSERT INTO deliveries(event_id,endpoint_id,target_url,payload,status,attempt_count) VALUES(1,1,'https://old.example.com','{\"x\":1}','DEAD',5)");
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
            try (var rows = sql.executeQuery("SELECT ep.active,ep.current_signing_key_id,d.signing_key_id,d.status,d.attempt_count,d.target_url,d.payload->>'x' AS x FROM endpoints ep JOIN deliveries d ON d.endpoint_id=ep.id")) {
                assertTrue(rows.next()); assertTrue(rows.getBoolean("active"));
                assertNull(rows.getObject("current_signing_key_id")); assertNull(rows.getObject("signing_key_id"));
                assertEquals("DEAD", rows.getString("status")); assertEquals(5, rows.getInt("attempt_count"));
                assertEquals("https://old.example.com", rows.getString("target_url")); assertEquals("1", rows.getString("x"));
            }
            String id = "00000000-0000-0000-0000-000000000001";
            sql.executeUpdate("INSERT INTO endpoint_signing_keys(id,endpoint_id,protection_key_id,nonce,ciphertext) VALUES('" + id + "',1,'master',decode(repeat('00',12),'hex'),decode(repeat('00',48),'hex'))");
            assertEquals(1, sql.executeUpdate("UPDATE endpoints SET current_signing_key_id='" + id + "' WHERE id=1"));
            assertEquals(1, sql.executeUpdate("UPDATE deliveries SET signing_key_id='" + id + "' WHERE id=1"));
            assertEquals("23503", assertThrows(SQLException.class, () -> sql.executeUpdate("UPDATE endpoints SET current_signing_key_id='" + id + "' WHERE id=2")).getSQLState());
            sql.executeUpdate("INSERT INTO deliveries(event_id,endpoint_id,target_url,payload) VALUES(1,2,'https://other.example.com','{}')");
            assertEquals("23503", assertThrows(SQLException.class, () -> sql.executeUpdate("UPDATE deliveries SET signing_key_id='" + id + "' WHERE endpoint_id=2")).getSQLState());
            assertEquals("23505", assertThrows(SQLException.class, () -> sql.executeUpdate("INSERT INTO endpoint_signing_keys VALUES('00000000-0000-0000-0000-000000000002',2,'master',decode(repeat('00',12),'hex'),decode(repeat('00',48),'hex'),clock_timestamp())")).getSQLState());
            for (String column : new String[]{"nonce", "ciphertext"}) {
                assertEquals("23514", assertThrows(SQLException.class, () -> sql.executeUpdate("UPDATE endpoint_signing_keys SET " + column + "=decode('00','hex')")).getSQLState());
            }
            assertEquals("23503", assertThrows(SQLException.class, () -> sql.executeUpdate("DELETE FROM endpoint_signing_keys")).getSQLState());
        }
    }
}
