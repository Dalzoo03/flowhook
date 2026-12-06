package dev.flowhook.deliveries;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class DeliveryReplayMigrationTest {
    @Container static final PostgreSQLContainer postgres=new PostgreSQLContainer("postgres:17-bookworm");
    @Test void preservesTerminalHistoryAndInitializesFirstRoundOnUpgrade() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()).target("5").load().migrate();
        try(var connection=java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var sql=connection.createStatement()) {
            sql.executeUpdate("INSERT INTO public.endpoints(project_id,name,url,event_type) VALUES(1,'old','https://old.example.com','demo')");
            sql.executeUpdate("INSERT INTO public.events(project_id,event_id,type,data) VALUES(1,'original','demo','{\"x\":1}')");
            sql.executeUpdate("INSERT INTO public.deliveries(event_id,endpoint_id,target_url,payload,status,attempt_count) VALUES(1,1,'https://old.example.com','{\"x\":1}','DEAD',5)");
            sql.executeUpdate("INSERT INTO public.delivery_attempts(delivery_id,attempt_no,finished_at,outcome,response_body) SELECT 1,g,clock_timestamp(),'HTTP_ERROR',decode('00ff','hex') FROM generate_series(1,5) g");
        }
        var latest=Flyway.configure().dataSource(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword()).load();
        assertEquals(7,latest.migrate().migrationsExecuted);
        try(var connection=java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var sql=connection.createStatement()) {
            try(var rows=sql.executeQuery("SELECT status,attempt_count,current_round,round_start_attempt,version,target_url,payload->>'x' AS x FROM public.deliveries")) {
                assertTrue(rows.next()); assertEquals("DEAD",rows.getString("status")); assertEquals(5,rows.getInt("attempt_count"));
                assertEquals(1,rows.getInt("current_round")); assertEquals(0,rows.getInt("round_start_attempt")); assertEquals(0,rows.getLong("version"));
                assertEquals("https://old.example.com",rows.getString("target_url")); assertEquals("1",rows.getString("x"));
            }
            try(var rows=sql.executeQuery("SELECT count(*) FROM public.delivery_attempts WHERE round_no=1 AND round_attempt_no=attempt_no AND outcome='HTTP_ERROR' AND response_body=decode('00ff','hex') AND finished_at IS NOT NULL")) {
                assertTrue(rows.next()); assertEquals(5,rows.getInt(1));
            }
        }
    }
}
