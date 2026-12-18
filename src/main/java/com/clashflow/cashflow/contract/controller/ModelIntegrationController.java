package com.clashflow.cashflow.contract.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.contract.model.ModelIntegrationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/models")
public class ModelIntegrationController {

    private final ModelIntegrationService models;

    public ModelIntegrationController(ModelIntegrationService models) {
        this.models = models;
    }

    @GetMapping("/integrations")
    public ApiResponse<?> integrations() {
        return ApiResponse.ok(models.status());
    }
}
