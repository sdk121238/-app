package com.example.vitiligo.data.local

import androidx.room.*

/** 每个工作区独立保存服务器资源快照；revision 不与本地 version 混用。 */
@Entity(tableName = "remote_resources")
data class RemoteResourceEntity(@PrimaryKey val key: String, val kind: String, val resourceId: String,
    val revision: Long, val json: String)

/** 发送前落盘完整请求及幂等键，超时或进程重启后仍以同一正文重试。 */
@Entity(tableName = "sync_operations")
data class SyncOperationEntity(@PrimaryKey val key: String, val method: String, val path: String,
    val body: String?, val idempotencyKey: String?, val etag: String?, val errorCode: String? = null)

/** 游标、上传会话、文件映射和临时快照均按工作区保存在数据库中。 */
@Entity(tableName = "sync_values")
data class SyncValueEntity(@PrimaryKey val key: String, val value: String)

@Dao interface SyncDao {
    /** 按资源键读取已确认的远端版本与正文。 */
    @Query("SELECT * FROM remote_resources WHERE `key` = :key") suspend fun resource(key: String): RemoteResourceEntity?
    /** 读取工作区全部远端基线，供快照对账使用。 */
    @Query("SELECT * FROM remote_resources") suspend fun resources(): List<RemoteResourceEntity>
    /** 保存服务器确认的资源版本，替换同键旧基线。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveResource(value: RemoteResourceEntity)
    /** 移除指定资源的远端基线。 */
    @Query("DELETE FROM remote_resources WHERE `key` = :key") suspend fun deleteResource(key: String)
    /** 读取尚待确认的请求，以便沿用正文和幂等键重试。 */
    @Query("SELECT * FROM sync_operations WHERE `key` = :key") suspend fun operation(key: String): SyncOperationEntity?
    /** 持久化请求及错误状态，支持进程重启后恢复。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveOperation(value: SyncOperationEntity)
    /** 清除已处理请求，结束该次重试记录。 */
    @Query("DELETE FROM sync_operations WHERE `key` = :key") suspend fun deleteOperation(key: String)
    /** 按键读取游标、上传会话或文件映射等同步状态。 */
    @Query("SELECT * FROM sync_values WHERE `key` = :key") suspend fun value(key: String): SyncValueEntity?
    /** 按键前缀读取同类同步状态或备份记录。 */
    @Query("SELECT * FROM sync_values WHERE `key` LIKE :prefix || '%'") suspend fun values(prefix: String): List<SyncValueEntity>
    /** 新增或替换同步状态，使下次同步能够继续。 */
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveValue(value: SyncValueEntity)
    /** 清除指定同步状态，避免继续沿用失效值。 */
    @Query("DELETE FROM sync_values WHERE `key` = :key") suspend fun deleteValue(key: String)
    /** 按前缀批量清除一组同步状态。 */
    @Query("DELETE FROM sync_values WHERE `key` LIKE :prefix || '%'") suspend fun clearValues(prefix: String)
}
