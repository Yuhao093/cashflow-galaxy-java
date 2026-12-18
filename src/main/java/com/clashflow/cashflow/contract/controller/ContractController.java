package com.clashflow.cashflow.contract.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.contract.service.ContractMutationService;
import com.clashflow.cashflow.contract.service.ContractPlanningService;
import com.clashflow.cashflow.contract.service.ContractQueryService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/contracts")
class ContractController {

    private final ContractQueryService contracts;
    private final ContractPlanningService planning;
    private final ContractMutationService mutations;

    ContractController(ContractQueryService contracts,
                       ContractPlanningService planning,
                       ContractMutationService mutations) {
        this.contracts = contracts;
        this.planning = planning;
        this.mutations = mutations;
    }

    @GetMapping("/overview")
    ApiResponse<?> overview(@RequestParam(required = false) String keyword,
                            @RequestParam(name = "include_deleted", defaultValue = "false") boolean includeDeleted,
                            @RequestParam(defaultValue = "20") int limit,
                            @RequestParam(defaultValue = "0") int offset) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);
        return ApiResponse.ok(contracts.overview(keyword, includeDeleted, safeLimit, safeOffset));
    }

    @GetMapping("/{contractId}")
    ApiResponse<?> contractDetail(@PathVariable int contractId,
                                  @RequestParam(name = "include_deleted", defaultValue = "false") boolean includeDeleted) {
        return ApiResponse.ok(contracts.contractDetail(contractId, includeDeleted));
    }

    @PostMapping("/sync")
    ApiResponse<?> syncContracts() {
        return new ApiResponse<>(0, "合同同步完成", mutations.syncLifecycle());
    }

    @PatchMapping("/{contractId}/classify")
    ApiResponse<?> classifyContract(@PathVariable int contractId,
                                     @RequestBody Map<String, Object> payload) {
        return new ApiResponse<>(0, "合同分类已更新", mutations.classify(contractId, payload));
    }

    @PatchMapping("/{contractId}")
    ApiResponse<?> updateContract(@PathVariable int contractId,
                                  @RequestBody Map<String, Object> payload) {
        return new ApiResponse<>(0, "合同修正已保存", mutations.update(contractId, payload));
    }

    @DeleteMapping("/{contractId}")
    ApiResponse<?> deleteContract(@PathVariable int contractId) {
        return new ApiResponse<>(0, "合同已软删除", mutations.softDelete(contractId));
    }

    @GetMapping("/receivable/dynamic")
    ApiResponse<?> receivableDynamic(@RequestParam(required = false) String keyword,
                                     @RequestParam(name = "group_by", defaultValue = "contract") String groupBy,
                                     @RequestParam(name = "contract_lifecycle", required = false) String contractLifecycle,
                                     @RequestParam(name = "item_lifecycle", required = false) String itemLifecycle,
                                     @RequestParam(name = "due_start", required = false) String dueStart,
                                     @RequestParam(name = "due_end", required = false) String dueEnd,
                                     @RequestParam(name = "include_closed", defaultValue = "false") boolean includeClosed) {
        return ApiResponse.ok(contracts.receivableDynamic(keyword, groupBy, contractLifecycle,
                itemLifecycle, dueStart, dueEnd, includeClosed));
    }

    @GetMapping("/receivable/alerts")
    ApiResponse<?> receivableAlerts(@RequestParam(name = "remind_days", defaultValue = "7") int remindDays,
                                    @RequestParam(name = "include_closed", defaultValue = "false") boolean includeClosed,
                                    @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(contracts.receivableAlerts(remindDays, includeClosed, keyword));
    }

    @GetMapping("/payable/dynamic")
    ApiResponse<?> payableDynamic(@RequestParam(required = false) String keyword,
                                  @RequestParam(name = "group_by", defaultValue = "contract") String groupBy,
                                  @RequestParam(name = "contract_lifecycle", required = false) String contractLifecycle,
                                  @RequestParam(name = "item_lifecycle", required = false) String itemLifecycle,
                                  @RequestParam(name = "pay_start", required = false) String payStart,
                                  @RequestParam(name = "pay_end", required = false) String payEnd,
                                  @RequestParam(name = "include_closed", defaultValue = "false") boolean includeClosed) {
        return ApiResponse.ok(contracts.payableDynamic(keyword, groupBy, contractLifecycle,
                itemLifecycle, payStart, payEnd, includeClosed));
    }

    @GetMapping("/payable/priority/config")
    ApiResponse<?> priorityConfig() {
        return ApiResponse.ok(contracts.getPriorityRules());
    }

    @PatchMapping("/payable/priority/config")
    ApiResponse<?> updatePriorityConfig(@RequestBody Map<String, Object> payload) {
        return new ApiResponse<>(0, "应付款优先级规则已更新", contracts.savePriorityRules(payload));
    }

    @GetMapping("/payable/priority/suggestions")
    ApiResponse<?> prioritySuggestions(@RequestParam(name = "available_funds", defaultValue = "0") double availableFunds,
                                       @RequestParam(name = "horizon_days", defaultValue = "30") int horizonDays) {
        return ApiResponse.ok(contracts.prioritySuggestions(availableFunds, horizonDays));
    }

    @GetMapping("/payable/plan")
    ApiResponse<?> payablePlan(@RequestParam(name = "remind_days", defaultValue = "7") int remindDays,
                               @RequestParam(name = "horizon_days", defaultValue = "30") int horizonDays,
                               @RequestParam(name = "available_funds", defaultValue = "0") double availableFunds) {
        return ApiResponse.ok(planning.payablePlan(remindDays, horizonDays, availableFunds));
    }

    @GetMapping("/cash-dispatch/decision-support")
    ApiResponse<?> cashDispatch(@RequestParam(name = "horizon_weeks", defaultValue = "12") int horizonWeeks,
                                @RequestParam(name = "daily_requirement", defaultValue = "300000") double dailyRequirement,
                                @RequestParam(name = "min_reserve_ratio", defaultValue = "0.3") double minReserveRatio) {
        return ApiResponse.ok(planning.cashDispatch(horizonWeeks, dailyRequirement, minReserveRatio));
    }

    @GetMapping("/cash-dispatch/idle-funds-management")
    ApiResponse<?> idleFunds(@RequestParam(name = "lookback_days", defaultValue = "30") int lookbackDays,
                             @RequestParam(name = "reserve_days", defaultValue = "7") int reserveDays,
                             @RequestParam(name = "min_idle_balance", defaultValue = "100000") double minIdleBalance,
                             @RequestParam(name = "annual_yield_rate", defaultValue = "0.018") double annualYieldRate) {
        return ApiResponse.ok(planning.idleFunds(lookbackDays, reserveDays, minIdleBalance, annualYieldRate));
    }

    @GetMapping("/investment/project-assessment")
    ApiResponse<?> investmentAssessment(@RequestParam(name = "horizon_weeks", defaultValue = "12") int horizonWeeks,
                                        @RequestParam(name = "daily_requirement", defaultValue = "300000") double dailyRequirement,
                                        @RequestParam(name = "min_reserve_ratio", defaultValue = "0.3") double minReserveRatio) {
        return ApiResponse.ok(planning.investmentAssessment(horizonWeeks, dailyRequirement, minReserveRatio));
    }
}
