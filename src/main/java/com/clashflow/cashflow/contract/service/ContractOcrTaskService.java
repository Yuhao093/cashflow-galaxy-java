package com.clashflow.cashflow.contract.service;

import com.clashflow.cashflow.common.BizException;
import com.clashflow.cashflow.contract.model.ContractVlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单机内存合同解析任务状态。
 *
 * <p>当前演示环境与原 Python 进程内任务一致，不持久化任务；服务重启后运行中任务会丢失。
 * 解析在线程内执行，前端通过任务 ID 轮询。</p>
 */
@Service
public class ContractOcrTaskService {

    private final ContractTextParser parser;
    private final ContractVlmClient vlmClient;
    private final ObjectMapper objectMapper;
    private final Map<String, Task> tasks = new ConcurrentHashMap<>();

    public ContractOcrTaskService(ContractTextParser parser,
                                  ContractVlmClient vlmClient,
                                  ObjectMapper objectMapper) {
        this.parser = parser;
        this.vlmClient = vlmClient;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> create(String fileName,
                                     byte[] fileBytes,
                                     String fileCategory,
                                     String mode,
                                     Integer maxPages) {
        String taskId = UUID.randomUUID().toString().replace("-", "");
        long now = System.currentTimeMillis();
        Task task = new Task(taskId, fileName, mode, now);
        tasks.put(taskId, task);

        Thread worker = new Thread(() -> runParse(task, fileName, fileBytes, fileCategory, maxPages),
                "contract-parse-" + taskId);
        worker.setDaemon(true);
        worker.start();

        return serialize(task, false);
    }

    public Map<String, Object> recognize(String fileName,
                                        byte[] fileBytes,
                                        String fileCategory,
                                        String mode,
                                        Integer maxPages) {
        ContractTextParser.ParseResult parsed = parser.parse(fileName, fileBytes, maxPages);
        Map<String, Object> result = buildResult(fileName, fileCategory, mode, parsed);
        enrichWithVlmIfNeeded(result, fileName, fileBytes, fileCategory, maxPages, parsed);
        return result;
    }

    public Map<String, Object> get(String taskId) {
        return serialize(require(taskId), true);
    }

    public Map<String, Object> cancel(String taskId) {
        Task task = require(taskId);
        synchronized (task) {
            if (!isTerminal(task.status)) {
                task.status = "cancelled";
                task.progress = 100;
                task.message = "任务已取消";
                task.updatedAt = System.currentTimeMillis();
            }
        }
        return serialize(task, false);
    }

    private void runParse(Task task,
                         String fileName,
                         byte[] fileBytes,
                         String fileCategory,
                         Integer maxPages) {
        try {
            updateProgress(task, 12, "已启动解析线程");
            ContractTextParser.ParseResult parsed = parser.parse(fileName, fileBytes, maxPages);
            if ("cancelled".equals(task.status)) return;

            updateProgress(task, 92, "识别完成，整理结构化结果");
            Map<String, Object> result = buildResult(fileName, fileCategory, task.mode, parsed);
            enrichWithVlmIfNeeded(result, fileName, fileBytes, fileCategory, maxPages, parsed);

            synchronized (task) {
                if ("cancelled".equals(task.status)) return;
                task.result = result;
                task.status = "succeeded";
                task.progress = 100;
                task.message = "解析完成";
                task.updatedAt = System.currentTimeMillis();
            }
        } catch (Exception e) {
            synchronized (task) {
                if ("cancelled".equals(task.status)) return;
                String message = e.getMessage() == null ? "合同解析失败" : e.getMessage();
                task.status = "failed";
                task.progress = 100;
                task.message = message;
                task.error = message;
                task.updatedAt = System.currentTimeMillis();
            }
        }
    }

    private Map<String, Object> buildResult(String fileName,
                                            String fileCategory,
                                            String requestedMode,
                                            ContractTextParser.ParseResult parsed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", "pdf-text");
        result.put("mode_requested", requestedMode);
        result.put("total_pages", parsed.totalPages());
        result.put("money_sentences", parsed.moneySentences());
        result.put("amount_candidates", parsed.candidates());
        result.put("contract_info", parsed.contractInfo());
        result.put("full_text", parsed.fullText());
        result.put("file_category", fileCategory == null || fileCategory.isBlank() ? "合同" : fileCategory);
        result.put("file_name", fileName);
        if (!parsed.warning().isBlank()) result.put("warning", parsed.warning());
        return result;
    }

    @SuppressWarnings("unchecked")
    private void enrichWithVlmIfNeeded(Map<String, Object> result,
                                       String fileName,
                                       byte[] fileBytes,
                                       String fileCategory,
                                       Integer maxPages,
                                       ContractTextParser.ParseResult parsed) {
        if (!vlmClient.ready()) return;
        String text = parsed.fullText() == null ? "" : parsed.fullText();
        boolean weakText = !parsed.warning().isBlank() || text.replaceAll("\\s", "").length() < 80;
        if (!weakText) return;

        try {
            String content = vlmClient.extractContract(fileBytes, fileName, fileCategory, maxPages);
            JsonNode root = objectMapper.readTree(unwrapJson(content));
            Map<String, Object> vlmResult = objectMapper.convertValue(root, Map.class);
            result.put("vlm_result", vlmResult);
            result.put("vlm_enriched", true);
            result.put("mode", "vlm");
            result.put("warning", "本地文本层不足，已使用VLM生成结构化结果，请人工核对金额、日期和主体。");

            Object infoValue = result.get("contract_info");
            Map<String, Object> info = infoValue instanceof Map<?, ?> map
                    ? (Map<String, Object>) map : new LinkedHashMap<>();
            for (String key : List.of("title", "party_a", "party_b", "customer_name",
                    "contract_no", "part_b_account", "start_date", "end_date")) {
                String value = root.path(key).asText("");
                if (!value.isBlank() && String.valueOf(info.getOrDefault(key, "")).isBlank()) {
                    info.put(key, value);
                }
            }
            result.put("contract_info", info);

            Object candidatesValue = result.get("amount_candidates");
            List<Object> candidates = candidatesValue instanceof List<?> list
                    ? new ArrayList<>(list) : new ArrayList<>();
            if (candidates.isEmpty() && root.path("items").isArray()) {
                for (JsonNode item : root.path("items")) {
                    double amount = item.path("amount").asDouble(0);
                    if (amount <= 0) continue;
                    Map<String, Object> candidate = new LinkedHashMap<>();
                    candidate.put("amount", amount);
                    candidate.put("sentence", item.path("remark").asText("VLM识别款项"));
                    candidate.put("due_date", item.path("due_date").asText(""));
                    candidate.put("bill_type", item.path("bill_type").asText("payable"));
                    candidates.add(candidate);
                }
                result.put("amount_candidates", candidates);
            }
        } catch (Exception e) {
            String warning = String.valueOf(result.getOrDefault("warning", ""));
            String message = "VLM识别失败，已保留本地解析结果：" + e.getMessage();
            result.put("warning", warning.isBlank() ? message : warning + "；" + message);
        }
    }

    private String unwrapJson(String content) {
        String text = content == null ? "" : content.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline >= 0) text = text.substring(firstNewline + 1);
            int fence = text.lastIndexOf("```");
            if (fence >= 0) text = text.substring(0, fence);
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) return text.substring(start, end + 1);
        return text;
    }

    private void updateProgress(Task task, int progress, String message) {
        synchronized (task) {
            if (isTerminal(task.status)) return;
            task.status = "running";
            task.progress = progress;
            task.message = message;
            task.updatedAt = System.currentTimeMillis();
        }
    }

    private Task require(String taskId) {
        Task task = tasks.get(taskId);
        if (task == null) throw new BizException(404, "任务不存在");
        return task;
    }

    private boolean isTerminal(String status) {
        return "succeeded".equals(status) || "failed".equals(status) || "cancelled".equals(status);
    }

    private Map<String, Object> serialize(Task task, boolean includeResult) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("task_id", task.taskId);
        data.put("status", task.status);
        data.put("progress", task.progress);
        data.put("message", task.message);
        data.put("file_name", task.fileName);
        data.put("mode", task.mode);
        data.put("created_at", task.createdAt / 1000.0);
        data.put("updated_at", task.updatedAt / 1000.0);
        if (task.error != null && !task.error.isBlank()) data.put("error", task.error);
        if (includeResult && "succeeded".equals(task.status) && task.result != null) {
            data.put("result", task.result);
        }
        return data;
    }

    private static final class Task {
        private final String taskId;
        private final String fileName;
        private final String mode;
        private final long createdAt;
        private volatile String status = "running";
        private volatile int progress = 5;
        private volatile String message = "任务已创建";
        private volatile String error = "";
        private volatile long updatedAt;
        private volatile Map<String, Object> result;

        private Task(String taskId, String fileName, String mode, long now) {
            this.taskId = taskId;
            this.fileName = fileName;
            this.mode = mode;
            this.createdAt = now;
            this.updatedAt = now;
        }
    }
}
