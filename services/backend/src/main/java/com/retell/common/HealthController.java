package com.retell.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class HealthController {
    private final JdbcTemplate jdbc;

    public HealthController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/health")
    public ApiResponse<Map<String, Object>> health() {
        Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
        return ApiResponse.of(Map.of(
                "status", Integer.valueOf(1).equals(one) ? "UP" : "DEGRADED",
                "database", "UP",
                "time", Instant.now().toString()));
    }
}
