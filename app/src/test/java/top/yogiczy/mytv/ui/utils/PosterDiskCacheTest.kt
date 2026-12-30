package top.yogiczy.mytv.ui.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 海报磁盘缓存容量治理测试
 */
class PosterDiskCacheTest {

    private fun tempDir(): File = Files.createTempDirectory("poster-cache-test").toFile()

    private fun write(dir: File, name: String, bytes: Int, lastModified: Long): File {
        val file = File(dir, name)
        file.writeBytes(ByteArray(bytes))
        file.setLastModified(lastModified)
        return file
    }

    @Test
    fun `未超限时不做任何删除`() {
        val dir = tempDir()
        write(dir, "poster_1.img", 100, 1_000L)
        write(dir, "poster_2.img", 100, 2_000L)

        assertEquals(0, PosterDiskCache.enforceLimit(dir, "poster_", maxBytes = 1_000L))
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test
    fun `超限时按最旧优先淘汰直到回到上限`() {
        val dir = tempDir()
        write(dir, "poster_old.img", 100, 1_000L)
        write(dir, "poster_mid.img", 100, 2_000L)
        write(dir, "poster_new.img", 100, 3_000L)

        // 总大小 300、上限 150：必须删掉最旧的两个才能回到上限以内
        val removed = PosterDiskCache.enforceLimit(dir, "poster_", maxBytes = 150L)

        assertEquals(2, removed)
        assertEquals(listOf("poster_new.img"), dir.listFiles()!!.map { it.name }.sorted())
    }

    @Test
    fun `只需删一个就能回到上限时只删最旧的一个`() {
        val dir = tempDir()
        write(dir, "poster_old.img", 100, 1_000L)
        write(dir, "poster_mid.img", 100, 2_000L)
        write(dir, "poster_new.img", 100, 3_000L)

        // 总大小 300、上限 250：删掉最旧的一个即回到上限以内
        val removed = PosterDiskCache.enforceLimit(dir, "poster_", maxBytes = 250L)

        assertEquals(1, removed)
        assertEquals(
            listOf("poster_mid.img", "poster_new.img"),
            dir.listFiles()!!.map { it.name }.sorted(),
        )
    }

    @Test
    fun `只处理指定前缀的文件`() {
        val dir = tempDir()
        write(dir, "poster_1.img", 100, 1_000L)
        write(dir, "iptv_v2.txt", 100, 1_000L)
        write(dir, "vod_1.txt", 100, 1_000L)

        PosterDiskCache.enforceLimit(dir, "poster_", maxBytes = 50L)

        val remaining = dir.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("iptv_v2.txt", "vod_1.txt"), remaining)
    }

    @Test
    fun `目录不存在或不可读时安全返回`() {
        val missing = File(tempDir(), "not-exists")

        assertEquals(0, PosterDiskCache.enforceLimit(missing, "poster_", maxBytes = 100L))
        // 上限非正数时直接跳过，避免误删全部缓存
        val dir = tempDir()
        write(dir, "poster_1.img", 100, 1_000L)
        assertEquals(0, PosterDiskCache.enforceLimit(dir, "poster_", maxBytes = 0L))
        assertTrue(dir.listFiles()!!.isNotEmpty())
    }
}
