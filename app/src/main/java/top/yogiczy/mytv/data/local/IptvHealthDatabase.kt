package top.yogiczy.mytv.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * 直播源（单条线路）健康分记录
 * 主键使用线路播放地址，同一地址在不同频道间共享健康分
 */
@Entity(tableName = "iptv_health")
data class IptvHealth(
    /** 线路播放地址 */
    @PrimaryKey val url: String,
    /** 健康分，初始 100，超时扣 30，低于 40 自动沉底 */
    val healthScore: Int = 100,
    /** 最近一次更新时间 */
    val updatedAt: Long = 0L,
)

@Dao
interface IptvHealthDao {
    @Query("SELECT * FROM iptv_health")
    suspend fun getAll(): List<IptvHealth>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: IptvHealth)

    /** 删除单条记录：订阅源更新后清理已不存在的线路地址（逐条删，避免空集合的 NOT IN 语义问题） */
    @Query("DELETE FROM iptv_health WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

/**
 * 直播源健康分数据库
 * 仅缓存探活/播放结果，数据可随时丢弃重建，因此不导出 schema、不做迁移
 */
@Database(entities = [IptvHealth::class], version = 1, exportSchema = false)
abstract class IptvHealthDatabase : RoomDatabase() {
    abstract fun iptvHealthDao(): IptvHealthDao

    companion object {
        private const val DB_NAME = "iptv_health.db"

        @Volatile
        private var instance: IptvHealthDatabase? = null

        fun getInstance(context: Context): IptvHealthDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    IptvHealthDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
    }
}
