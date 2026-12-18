package com.clashflow.cashflow.galaxy.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.galaxy.service.CashFlowQueries;
import com.clashflow.cashflow.galaxy.service.GalaxyGraphService;
import com.clashflow.cashflow.galaxy.service.GalaxyService;
import com.clashflow.cashflow.common.DateTimes;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/galaxy")
class GalaxyController {
    private final CashFlowQueries queries;
    private final GalaxyService galaxy;
    private final GalaxyGraphService graphs;

    GalaxyController(CashFlowQueries queries, GalaxyService galaxy, GalaxyGraphService graphs) {
        this.queries = queries;
        this.galaxy = galaxy;
        this.graphs = graphs;
    }

    @GetMapping("/overview")
    ApiResponse<?> overview(@RequestParam(defaultValue = "month") String period,
                            @RequestParam(name = "date_from", required = false) String dateFrom,
                            @RequestParam(name = "date_to", required = false) String dateTo) {
        return ApiResponse.ok(galaxy.overview(period, DateTimes.parseDateOrNull(dateFrom), DateTimes.parseDateOrNull(dateTo)));
    }
    @GetMapping("/companies") ApiResponse<?> companies() { return ApiResponse.ok(queries.companies()); }

    @GetMapping("/legacy-option")
    ApiResponse<?> legacyOption(@RequestParam(name = "date_from", required = false) String dateFrom,
                                @RequestParam(name = "date_to", required = false) String dateTo) {
        return ApiResponse.ok(Map.of("option", graphs.rootOption(
                DateTimes.parseDateOrNull(dateFrom), DateTimes.parseDateOrNull(dateTo))));
    }

    @GetMapping("/subgraph/{entityType}/{entityId:.+}")
    ApiResponse<?> subgraph(@PathVariable String entityType,
                            @PathVariable String entityId,
                            @RequestParam(name = "date_from", required = false) String dateFrom,
                            @RequestParam(name = "date_to", required = false) String dateTo) {
        return ApiResponse.ok(Map.of("option", graphs.subgraphOption(
                entityType, entityId,
                DateTimes.parseDateOrNull(dateFrom), DateTimes.parseDateOrNull(dateTo))));
    }

    @GetMapping("/drilldown/{bankName:.+}")
    ApiResponse<?> drilldown(@PathVariable String bankName,
                             @RequestParam(name = "scope_type", required = false) String scopeType,
                             @RequestParam(name = "scope_id", required = false) String scopeId,
                             @RequestParam(name = "date_from", required = false) String dateFrom,
                             @RequestParam(name = "date_to", required = false) String dateTo) {
        return ApiResponse.ok(Map.of("option", graphs.drilldownOption(
                bankName, scopeType, scopeId,
                DateTimes.parseDateOrNull(dateFrom), DateTimes.parseDateOrNull(dateTo))));
    }

    @GetMapping("/summary") ApiResponse<?> summary(@RequestParam Map<String,String> q) { return ApiResponse.ok(queries.summary(q)); }
    @GetMapping("/bank-flow") ApiResponse<?> bank(@RequestParam Map<String,String> q) { return ApiResponse.ok(Map.of("rows",queries.bankFlow(q))); }
    @GetMapping("/trend") ApiResponse<?> trend(@RequestParam Map<String,String> q) { return ApiResponse.ok(Map.of("option",queries.trend(q))); }
    @GetMapping("/records") Map<String,Object> records(@RequestParam Map<String,String> q) { return queries.records(q,30,true); }
}
