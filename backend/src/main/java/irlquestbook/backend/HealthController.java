package irlquestbook.backend;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Confirm that the migrated schema is reachable without revealing connection details. */
@RestController
class HealthController {
    private final JdbcTemplate db;

    HealthController(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/api/v1/health")
    Map<String, String> health() {
        db.queryForList("SELECT revision FROM pages LIMIT 0");
        return Map.of("status", "UP");
    }
}
