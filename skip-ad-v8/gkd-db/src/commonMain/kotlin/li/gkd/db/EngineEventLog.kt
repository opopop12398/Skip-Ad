package li.gkd.db

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * 详细引擎日志（v8.0.6 双通道日志体系的“详细”通道）。
 * 简洁通道 = action_log（「应用」触发「规则」）；本表记录引擎全链路技术事件
 * （服务生命周期 / 规则执行与失败原因 / 匹配未命中汇总 / 配置变更 / 订阅状态），通过
 * action_log_id 与简洁条目一一关联（同事务回填）。容量：保留最近 1200 条
 * （v8.0.8：800 → 1200，匹配未命中汇总按应用 8 秒窗口节流，填充速率有界）。
 */
@Entity(tableName = "engine_event_log")
data class EngineEventLog(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "ctime") val ctime: Long,
    /** 0=info 1=warn 2=error */
    @ColumnInfo(name = "level") val level: Int = 0,
    /** service_connected / service_disconnected / action_performed / action_failed / match_miss / app_no_rules / subscription_seeded / subscription_reenabled / subscription_state / subscription_update_failed / config_changed */
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "app_id") val appId: String? = null,
    @ColumnInfo(name = "action_log_id") val actionLogId: Long? = null,
    @ColumnInfo(name = "message") val message: String,
    /** 紧凑 JSON 附加字段（EngineEventDetail 序列化：actionType/result/reason 等） */
    @ColumnInfo(name = "detail") val detail: String? = null,
) {
    @Dao
    interface EngineEventLogDao {
        @Insert suspend fun insert(vararg objects: EngineEventLog): List<Long>

        @Query("SELECT * FROM engine_event_log ORDER BY id DESC LIMIT :limit")
        suspend fun queryLatest(limit: Int): List<EngineEventLog>

        /** v8.1.8：按简洁条目 id 取其关联的详细行（action_performed/action_failed，同事务回填）。 */
        @Query(
            "SELECT * FROM engine_event_log WHERE action_log_id = :actionLogId ORDER BY id DESC LIMIT 1",
        )
        suspend fun queryByActionLogId(actionLogId: Long): EngineEventLog?

        /**
         * v8.1.8：按 eventId 取跳过结果行（splash_dismissed / action_no_effect /
         * result_unknown）。三类结果行的 message 尾部/中部均携带 eventId（格式
         * E<base36>-<base36>，字符集不含 SQL LIKE 通配符，子串匹配安全）。
         */
        @Query(
            "SELECT * FROM engine_event_log WHERE kind IN ('splash_dismissed','action_no_effect','result_unknown') " +
                "AND message LIKE :eventIdPattern LIMIT 1",
        )
        suspend fun queryOutcomeByEventId(eventIdPattern: String): EngineEventLog?

        @Query("SELECT COUNT(*) FROM engine_event_log") fun count(): Flow<Int>

        @Query(
            """
            DELETE FROM engine_event_log
            WHERE id <= (
                    SELECT id FROM engine_event_log ORDER BY id DESC LIMIT 1 OFFSET 1200
                )
        """,
        )
        suspend fun deleteKeepLatest(): Int
    }
}
