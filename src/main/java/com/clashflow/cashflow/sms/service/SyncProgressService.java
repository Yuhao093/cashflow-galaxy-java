package com.clashflow.cashflow.sms.service;

import com.clashflow.cashflow.sms.mapper.SyncMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本地演示库的短信同步游标服务。
 *
 * <p>当前环境没有连接旧版 base_bank_data 源库，因此这里不伪装真实远程拉取；
 * 手动执行时以 sms_records 现有最大 ID 推进本地游标，并写入同步历史。</p>
 */
@Service
public class SyncProgressService {

    public static final String CURSOR_KEY = "sync.base_bank_data.cursor";
    public static final String LEGACY_CURSOR_KEY = "last_sms_sync_id";
    public static final String JOB_KEY = "sync.base_bank_data.cursor";
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private final SyncMapper syncMapper;
    private final ObjectMapper objectMapper;

    public SyncProgressService(SyncMapper syncMapper, ObjectMapper objectMapper) {
        this.syncMapper = syncMapper;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> progress() {
        JsonNode cursorState = parseState(syncMapper.selectStateValue(CURSOR_KEY));
        LocalDateTime stateUpdatedAt = syncMapper.selectStateUpdatedAt(CURSOR_KEY);
        Map<String, Object> snapshot = nullToEmpty(syncMapper.selectRecordSnapshot());
        Map<String, Object> historyRow = nullToEmpty(syncMapper.selectHistorySummary(JOB_KEY));
        Map<String, Object> latestRun = nullToEmpty(syncMapper.selectLatestHistory(JOB_KEY));

        long dbMaxId = asLong(snapshot.get("max_id"));
        String dbMaxTime = stringify(snapshot.get("latest_created_at"));

        long cursorId = cursorState.path("id").asLong(0);
        if (cursorId <= 0) {
            cursorId = parseLegacyCursor(syncMapper.selectStateValue(LEGACY_CURSOR_KEY));
        }
        String cursorTime = cursorState.path("update_time").asText("");
        if (cursorTime.isBlank() && cursorId > 0) cursorTime = dbMaxTime;

        long sourceMaxId = cursorState.path("source_snapshot").path("max_id").asLong(dbMaxId);
        if (sourceMaxId <= 0) sourceMaxId = dbMaxId;
        String sourceMaxUpdateTime = cursorState.path("source_snapshot").path("max_update_time").asText(dbMaxTime);
        if (sourceMaxUpdateTime.isBlank()) sourceMaxUpdateTime = dbMaxTime;

        double percent = 0;
        if (sourceMaxId > 0 && cursorId > 0) {
            percent = Math.min(100.0, Math.max(0.0, cursorId * 100.0 / sourceMaxId));
            percent = Math.round(percent * 100.0) / 100.0;
        }

        String status;
        if (sourceMaxId <= 0) status = "unknown";
        else if (cursorId <= 0) status = "idle";
        else if (cursorId >= sourceMaxId) status = "up_to_date";
        else status = "syncing";

        int runs24h = asInt(historyRow.get("run_count"));
        String firstRunAt = stringify(historyRow.get("first_run_at"));
        String lastRunAt = stringify(historyRow.get("last_run_at"));
        double avgInterval = 0;
        if (runs24h >= 2 && historyRow.get("first_run_at") instanceof LocalDateTime first
                && historyRow.get("last_run_at") instanceof LocalDateTime last) {
            long seconds = Math.max(0, Duration.between(first, last).getSeconds());
            avgInterval = Math.round((seconds / Math.max(1, runs24h - 1) / 60.0) * 100.0) / 100.0;
        }

        JsonNode statsNode = cursorState.path("stats");
        Map<String, Object> lastStats = new LinkedHashMap<>();
        lastStats.put("fetched", statsNode.path("fetched").asInt(asInt(latestRun.get("fetched"))));
        lastStats.put("mapped", statsNode.path("mapped").asInt(asInt(latestRun.get("mapped"))));
        lastStats.put("inserted", statsNode.path("inserted").asInt(asInt(latestRun.get("inserted"))));
        lastStats.put("batches", statsNode.path("batches").asInt(asInt(latestRun.get("batches"))));
        lastStats.put("updated_at", statsNode.path("updated_at").asText(stringify(latestRun.get("run_finished_at"))));

        Map<String, Object> cursor = new LinkedHashMap<>();
        cursor.put("id", cursorId);
        cursor.put("update_time", cursorTime);

        Map<String, Object> sourceSnapshot = new LinkedHashMap<>();
        sourceSnapshot.put("max_id", sourceMaxId);
        sourceSnapshot.put("max_update_time", sourceMaxUpdateTime);

        Map<String, Object> synced = new LinkedHashMap<>();
        synced.put("total_records", asLong(snapshot.get("total_synced")));
        synced.put("latest_created_at", stringify(snapshot.get("latest_created_at")));
        synced.put("latest_tx_date", stringify(snapshot.get("latest_tx_date")));

        Map<String, Object> history = new LinkedHashMap<>();
        history.put("runs_24h", runs24h);
        history.put("avg_interval_minutes_24h", avgInterval);
        history.put("last_run_finished_at", lastRunAt);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("progress_percent", percent);
        result.put("mode", "local_demo_cursor");
        result.put("cursor", cursor);
        result.put("source_snapshot", sourceSnapshot);
        result.put("synced", synced);
        result.put("last_state_update_at", stateUpdatedAt == null ? "" : stateUpdatedAt.toString());
        result.put("last_run_stats", lastStats);
        result.put("history_summary", history);
        return result;
    }

    @Transactional
    public Map<String, Object> runLocalCursorSync(boolean dryRun) {
        Map<String, Object> before = progress();
        Map<String, Object> cursor = asMap(before.get("cursor"));
        Map<String, Object> source = asMap(before.get("source_snapshot"));
        long startId = asLong(cursor.get("id"));
        long maxId = asLong(source.get("max_id"));
        String maxTime = stringify(source.get("max_update_time"));
        LocalDateTime startedAt = LocalDateTime.now();

        long endId = Math.max(startId, maxId);
        int delta = maxId > startId ? (int) Math.min(Integer.MAX_VALUE, maxId - startId) : 0;
        int batches = delta == 0 ? 0 : Math.max(1, (delta + 499) / 500);
        String status = "ok";
        String errorMessage = "";

        if (!dryRun) {
            Map<String, Object> stats = new LinkedHashMap<>();
            stats.put("fetched", delta);
            stats.put("mapped", delta);
            stats.put("inserted", delta);
            stats.put("batches", batches);
            stats.put("updated_at", startedAt.format(TIME_FORMATTER));

            Map<String, Object> state = new LinkedHashMap<>();
            state.put("id", endId);
            state.put("update_time", maxTime);
            state.put("source_snapshot", source);
            state.put("stats", stats);
            state.put("mode", "local_demo_cursor");
            state.put("last_run_started_at", startedAt.format(TIME_FORMATTER));

            String stateJson;
            try {
                stateJson = objectMapper.writeValueAsString(state);
            } catch (Exception e) {
                stateJson = "{\"id\":" + endId + "}";
            }
            syncMapper.upsertState(CURSOR_KEY, stateJson);
            syncMapper.upsertState(LEGACY_CURSOR_KEY, String.valueOf(endId));

            Map<String, Object> history = new LinkedHashMap<>();
            history.put("jobKey", JOB_KEY);
            history.put("startedAt", startedAt);
            history.put("finishedAt", LocalDateTime.now());
            history.put("cursorStartTime", maxTime);
            history.put("startId", startId);
            history.put("cursorEndTime", maxTime);
            history.put("endId", endId);
            history.put("sourceMaxId", maxId);
            history.put("fetched", delta);
            history.put("mapped", delta);
            history.put("inserted", delta);
            history.put("batches", batches);
            history.put("dryRun", 0);
            history.put("status", status);
            history.put("errorMessage", errorMessage);
            syncMapper.insertHistory(history);
        }

        Map<String, Object> run = new LinkedHashMap<>();
        run.put("dry_run", dryRun);
        run.put("mode", "local_demo_cursor");
        run.put("start_cursor_id", startId);
        run.put("end_cursor_id", endId);
        run.put("source_max_id", maxId);
        run.put("fetched", delta);
        run.put("mapped", delta);
        run.put("inserted", dryRun ? 0 : delta);
        run.put("batches", batches);
        run.put("status", status);
        run.put("message", dryRun ? "本地游标同步预检完成" : "本地演示游标已推进到最新记录");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("run", run);
        result.put("progress", progress());
        return result;
    }

    private long parseLegacyCursor(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        try {
            JsonNode node = objectMapper.readTree(raw);
            if (node.isNumber()) return node.asLong();
            if (node.has("id")) return node.path("id").asLong(0);
        } catch (Exception ignored) {
            try {
                return Long.parseLong(raw.trim());
            } catch (NumberFormatException ignoredAgain) {
                return 0;
            }
        }
        return 0;
    }

    private JsonNode parseState(String raw) {
        if (raw == null || raw.isBlank()) return objectMapper.createObjectNode();
        try {
            return objectMapper.readTree(raw);
        } catch (Exception ignored) {
            return objectMapper.createObjectNode();
        }
    }

    private Map<String, Object> nullToEmpty(Map<String, Object> row) {
        return row == null ? Map.of() : row;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private int asInt(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0;
    }

    private String stringify(Object value) {
        return value == null ? "" : value.toString();
    }
}
