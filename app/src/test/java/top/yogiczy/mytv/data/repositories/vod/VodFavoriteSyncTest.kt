package top.yogiczy.mytv.data.repositories.vod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.entities.VodPlaybackRequest
import top.yogiczy.mytv.data.entities.VodPosterItem

/**
 * 收藏版本同步与收藏载体回归
 */
class VodFavoriteSyncTest {

    private fun item(
        name: String = "狂飙",
        year: String = "2023",
        poster: String = "https://img/poster.jpg",
        description: String = "简介",
        contentType: String? = "剧集",
    ) = VodPosterItem(
        name = name,
        year = year,
        poster = poster,
        description = description,
        contentType = contentType,
    )

    @Test
    fun `收藏版本号每次写入递增`() {
        val tracker = FavoriteVersionTracker()
        assertEquals(0, tracker.version.value)
        tracker.bump()
        assertEquals(1, tracker.version.value)
        tracker.bump()
        assertEquals(2, tracker.version.value)
    }

    @Test
    fun `收藏列表按 uniqueKey 去重并保留完整字段`() {
        val target = item()
        val (addedList, added) = toggleFavoriteList(emptyList(), target)
        assertTrue(added)
        assertEquals(1, addedList.size)
        assertSame(target, addedList.first())

        // 清洗片名 + 年份相同即视为同一条，取消收藏不新增副本
        val sameKey = item(name = "《狂飙》")
        val (removedList, removed) = toggleFavoriteList(addedList, sameKey)
        assertFalse(removed)
        assertTrue(removedList.isEmpty())

        // 空年份与带年份按 uniqueKey 独立保存，不破坏既有契约
        val emptyYear = item(year = "")
        val (mixedList, mixedAdded) = toggleFavoriteList(addedList, emptyYear)
        assertTrue(mixedAdded)
        assertEquals(2, mixedList.size)
    }

    @Test
    fun `播放请求携带完整收藏载体`() {
        val favorite = item()
        val request = VodPlaybackRequest(
            vodKey = favorite.uniqueKey,
            title = favorite.name,
            favoriteItem = favorite,
        )

        assertSame(favorite, request.favoriteItem)
        assertEquals(favorite.uniqueKey, request.favoriteItem?.uniqueKey)
        // copy（换线/切集）不会丢失收藏载体
        assertSame(favorite, request.copy(playUrl = "https://play").favoriteItem)
    }
}
