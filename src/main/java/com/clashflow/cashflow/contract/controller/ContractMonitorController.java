package com.clashflow.cashflow.contract.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.contract.service.ContractMonitorService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1")
class ContractMonitorController {

    private final ContractMonitorService monitor;

    ContractMonitorController(ContractMonitorService monitor) {
        this.monitor = monitor;
    }

    @GetMapping({"/contracts-monitor/alerts", "/contracts/alerts"})
    ApiResponse<?> alerts(@RequestParam(name = "horizon_days", defaultValue = "7") int horizonDays,
                          @RequestParam(name = "daily_requirement", defaultValue = "300000") double dailyRequirement,
                          @RequestParam(name = "min_reserve_ratio", defaultValue = "0.3") double minReserveRatio) {
        return ApiResponse.ok(monitor.alerts(horizonDays, dailyRequirement, minReserveRatio));
    }

    @GetMapping({"/contracts-monitor/match/candidates", "/contracts/match/candidates"})
    ApiResponse<?> smsCandidates(@RequestParam(defaultValue = "20") int limit,
                                 @RequestParam(defaultValue = "0") int offset,
                                 @RequestParam(name = "amount_tolerance", defaultValue = "0.01") double amountTolerance) {
        return ApiResponse.ok(monitor.smsCandidates(limit, offset, amountTolerance));
    }

    @GetMapping({"/contracts-monitor/match/bill-candidates", "/contracts/match/bill-candidates"})
    ApiResponse<?> billCandidates(@RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(defaultValue = "0") int offset,
                                  @RequestParam(name = "amount_tolerance", defaultValue = "0.01") double amountTolerance) {
        return ApiResponse.ok(monitor.billCandidates(limit, offset, amountTolerance));
    }

    @PostMapping({"/contracts-monitor/match/confirm", "/contracts/match/confirm"})
    ApiResponse<?> confirm(@RequestBody Map<String, Object> payload) {
        int messageId = intValue(payload.get("message_id"));
        int billId = intValue(payload.get("bill_id"));
        return new ApiResponse<>(0, "匹配确认成功", monitor.confirm(messageId, billId));
    }

    private int intValue(Object value) {
        if (value instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return -1;
        }
    }
}
