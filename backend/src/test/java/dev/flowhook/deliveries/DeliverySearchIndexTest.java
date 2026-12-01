package dev.flowhook.deliveries;

import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class DeliverySearchIndexTest {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-bookworm");

    @Test void indexesSparseEndpointSearchWithoutChangingResults() throws Exception {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .target("7").load().migrate();
        try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             var sql = connection.createStatement()) {
            sql.executeUpdate("INSERT INTO public.endpoints(project_id,name,url,event_type) SELECT 1,'target-'||g,'https://example.com','demo' FROM generate_series(1,2) g");
            sql.executeUpdate("INSERT INTO public.events(project_id,event_id,type,data) SELECT 1,'search-'||g,'demo','{}'::jsonb FROM generate_series(1,10000) g");
            sql.executeUpdate("INSERT INTO public.deliveries(event_id,endpoint_id,target_url,payload) SELECT id,CASE WHEN id%100=0 THEN 2 ELSE 1 END,'https://example.com','{}'::jsonb FROM public.events");
            sql.execute("ANALYZE public.events");
            sql.execute("ANALYZE public.endpoints");
            sql.execute("ANALYZE public.deliveries");
            String query = DeliveryQueries.SELECT + " WHERE e.project_id=1 AND d.endpoint_id=2 ORDER BY d.id DESC LIMIT 21";
            String before = plan(sql, query);
            Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()).load().migrate();
            String after = plan(sql, query);
            System.out.println("Endpoint search BEFORE:\n" + before + "AFTER:\n" + after);
            assertTrue(after.contains("idx_deliveries_endpoint_id"), after);
            try (var rows = sql.executeQuery(query)) {
                for (int i=0; i<21; i++) {
                    assertTrue(rows.next());
                    assertEquals(10000-i*100, rows.getLong("id"));
                    assertEquals(2, rows.getLong("endpoint_id"));
                }
                assertFalse(rows.next());
            }
            assertEquals(10000L, count(sql));
        }
    }
    private static String plan(java.sql.Statement sql, String query) throws Exception {
        var text = new StringBuilder();
        try (var rows = sql.executeQuery("EXPLAIN (ANALYZE, BUFFERS) " + query)) {
            while(rows.next()) text.append(rows.getString(1)).append('\n');
        }
        return text.toString();
    }
    private static long count(java.sql.Statement sql) throws Exception {
        try(var rows=sql.executeQuery("SELECT count(*) FROM public.deliveries")){ rows.next(); return rows.getLong(1); }
    }
}
