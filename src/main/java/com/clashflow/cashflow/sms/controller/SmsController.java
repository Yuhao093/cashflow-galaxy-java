package com.clashflow.cashflow.sms.controller;

import com.clashflow.cashflow.common.ApiResponse;
import com.clashflow.cashflow.common.DateTimes;
import com.clashflow.cashflow.galaxy.service.CashFlowQueries;
import com.clashflow.cashflow.sms.dto.*;
import com.clashflow.cashflow.sms.service.*;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/sms")
public class SmsController {
    private final SmsTemplateService templates;
    private final TemplateGenerationService generation;
    private final SmsIngestionService ingestion;
    private final SmsEventService events;
    private final CashFlowQueries queries;
    private final SyncProgressService syncProgress;

    public SmsController(SmsTemplateService templates, TemplateGenerationService generation,
                         SmsIngestionService ingestion, SmsEventService events,
                         CashFlowQueries queries, SyncProgressService syncProgress) {
        this.templates = templates;
        this.generation = generation;
        this.ingestion = ingestion;
        this.events = events;
        this.queries = queries;
        this.syncProgress = syncProgress;
    }

    @GetMapping("/templates")
    public ApiResponse<?> templates() {
        var rows = templates.listAll();
        return ApiResponse.ok(Map.of("count", rows.size(), "templates", rows));
    }

    @PostMapping("/templates")
    public ApiResponse<?> create(@Valid @RequestBody SmsTemplateCreateRequest input) {
        return ApiResponse.ok("模板已创建", templates.create(input));
    }

    @PatchMapping("/templates/{id}")
    public ApiResponse<?> update(@PathVariable long id, @Valid @RequestBody SmsTemplateUpdateRequest input) {
        return ApiResponse.ok("模板已更新", templates.update(id, input));
    }

    @DeleteMapping("/templates/{id}")
    public ApiResponse<?> delete(@PathVariable long id) {
        templates.delete(id);
        return ApiResponse.okMessage("模板已删除");
    }

    @PostMapping("/templates/generate-regex")
    public ApiResponse<?> generate(@Valid @RequestBody SmsTemplateGenerateRequest input) {
        return ApiResponse.ok(generation.generate(input));
    }

    @GetMapping("/templates/models")
    public ApiResponse<?> models() { return ApiResponse.ok(generation.models()); }

    @GetMapping("/templates/probe-model")
    public ApiResponse<?> probe(@RequestParam(defaultValue = "") String model) {
        return ApiResponse.ok(generation.probe(model));
    }

    @GetMapping("/test")
    public ApiResponse<?> test(@RequestParam String content) {
        var parsed = ingestion.parse(content, LocalDateTime.now());
        return parsed.isPresent() ? ApiResponse.ok(Map.of("parsed", parsed.get())) : ApiResponse.error(1, "短信格式未识别");
    }

    @PostMapping(value = "/receive", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<?> receiveJson(@RequestBody Map<String, Object> input) { return receive(input); }

    @PostMapping(value = "/receive", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE})
    public ApiResponse<?> receiveForm(@RequestParam Map<String, String> input) { return receive(input); }

    private ApiResponse<?> receive(Map<String, ?> input) {
        String text = first(input, "content", "msg", "text");
        return ingestion.ingest(text, DateTimes.parseRef(first(input, "date", "time")), first(input, "from", "sender"));
    }

    private static String first(Map<String, ?> input, String... keys) {
        for (String key : keys) if (input.get(key) instanceof String s && !s.isBlank()) return s;
        return "";
    }

    @GetMapping("/events")
    public ApiResponse<?> events(@RequestParam(defaultValue="100") int limit) {
        return ApiResponse.ok(Map.of("events", events.list(limit)));
    }

    @DeleteMapping("/events/{id}")
    public ApiResponse<?> clear(@PathVariable long id) {
        return events.clear(id) ? ApiResponse.okMessage("事件已清除") : ApiResponse.error(404, "事件不存在或已清除");
    }

    @GetMapping("/sync-progress")
    public ApiResponse<?> syncProgress() {
        return ApiResponse.ok(syncProgress.progress());
    }

    @PostMapping("/sync/run")
    public ApiResponse<?> runSync(@RequestBody(required = false) Map<String, Object> payload) {
        boolean dryRun = payload != null && Boolean.TRUE.equals(payload.get("dry_run"));
        return ApiResponse.ok(dryRun ? "同步预检完成" : "模拟同步完成", syncProgress.runLocalCursorSync(dryRun));
    }

    @GetMapping("/records")
    public Map<String, Object> records(@RequestParam Map<String, String> query) {
        return queries.records(query, 20, false);
    }
}
