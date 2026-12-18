package com.clashflow.cashflow.health;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
class HealthController {
    @GetMapping("/api/v1/health")
    Map<String,String> health() {
        return Map.of("status", "ok", "service", "cashflow-galaxy-java");
    }
}
