package com.clashflow.cashflow.sms.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 短信/银行流水同步游标与运行历史查询。
 */
@Mapper
public interface SyncMapper {

    @Select("SELECT state_value FROM sync_state WHERE state_key = #{key} LIMIT 1")
    String selectStateValue(@Param("key") String key);

    @Select("SELECT update_datetime FROM sync_state WHERE state_key = #{key} LIMIT 1")
    LocalDateTime selectStateUpdatedAt(@Param("key") String key);

    @Select("""
            SELECT COALESCE(COUNT(*), 0) AS total_synced,
                   MAX(created_at) AS latest_created_at,
                   MAX(tx_date) AS latest_tx_date,
                   COALESCE(MAX(id), 0) AS max_id
            FROM sms_records
            WHERE source IN ('sms', 'base_bank_data')
            """)
    Map<String, Object> selectRecordSnapshot();

    @Select("""
            SELECT fetched, mapped, inserted, batches, status, error_message,
                   run_started_at, run_finished_at, cursor_start_id, cursor_end_id,
                   source_max_id, cursor_start_time, cursor_end_time
            FROM sync_run_history
            WHERE job_key = #{key}
            ORDER BY id DESC
            LIMIT 1
            """)
    Map<String, Object> selectLatestHistory(@Param("key") String key);

    @Select("""
            SELECT COUNT(*) AS run_count,
                   MIN(run_finished_at) AS first_run_at,
                   MAX(run_finished_at) AS last_run_at
            FROM sync_run_history
            WHERE job_key = #{key}
              AND status = 'ok'
              AND is_dry_run = 0
              AND run_finished_at >= DATE_SUB(NOW(), INTERVAL 24 HOUR)
            """)
    Map<String, Object> selectHistorySummary(@Param("key") String key);

    @Update("""
            INSERT INTO sync_state(state_key, state_value, update_datetime)
            VALUES (#{key}, #{value}, NOW(6))
            ON DUPLICATE KEY UPDATE state_value = VALUES(state_value), update_datetime = NOW(6)
            """)
    int upsertState(@Param("key") String key, @Param("value") String value);

    @Insert("""
            INSERT INTO sync_run_history
                (job_key, run_started_at, run_finished_at, cursor_start_time, cursor_start_id,
                 cursor_end_time, cursor_end_id, source_max_id, fetched, mapped, inserted,
                 batches, is_dry_run, status, error_message)
            VALUES
                (#{jobKey}, #{startedAt}, #{finishedAt}, #{cursorStartTime}, #{startId},
                 #{cursorEndTime}, #{endId}, #{sourceMaxId}, #{fetched}, #{mapped}, #{inserted},
                 #{batches}, #{dryRun}, #{status}, #{errorMessage})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertHistory(Map<String, Object> history);
}
