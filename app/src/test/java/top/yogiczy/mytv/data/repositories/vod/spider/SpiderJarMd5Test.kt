package top.yogiczy.mytv.data.repositories.vod.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yogiczy.mytv.data.repositories.vod.VodSiteIssueCategory
import top.yogiczy.mytv.data.repositories.vod.classifyVodSiteIssue

/**
 * spider 包 md5 校验放宽后的行为测试
 *
 * 真实配置（tvbox.json）里声明的 md5 经常过期：实测 21 个站点声明的 md5 与实际包全部不一致，
 * 例：candymuj.jar 声明 ec8ab1…、实际 9f391d…。
 * 旧逻辑直接拒绝加载 → 这些站点全部不可用；新逻辑只记一条告警并继续加载，
 * 因此这里重点保证两件事：md5 不符不再是「不可用」，告警又必须落在独立分类里。
 */
class SpiderJarMd5Test {

    @Test
    fun `md5 不符不再拒绝加载，只产生一条告警`() {
        val check = checkJarMd5(
            expectedMd5 = "ec8ab1d0c1f2b3a49586776859a0b1c2",
            actualMd5 = "9f391d7a1b2c3d4e5f60718293a4b5c6",
        )

        assertTrue("md5 不符应返回 Mismatched（告警），而不是抛异常/拒绝加载", check is JarMd5Check.Mismatched)

        val warning = (check as JarMd5Check.Mismatched).warning
        assertTrue("告警要说明已忽略校验继续加载", warning.contains("已忽略校验继续加载"))
        assertTrue("告警要带上声明的 md5 片段", warning.contains("ec8ab1"))
        assertTrue("告警要带上实际的 md5 片段", warning.contains("9f391d"))
    }

    @Test
    fun `md5 不符的告警落在独立分类，不与校验失败混为一谈`() {
        val warning = md5MismatchWarning("ec8ab1d0c1f2b3a49586776859a0b1c2", "9f391d7a1b2c3d4e5f60718293a4b5c6")

        assertEquals(
            VodSiteIssueCategory.MD5_MISMATCH_IGNORED,
            classifyVodSiteIssue(warning),
        )
        // 旧的「md5 校验失败=不可用」分类仍要能识别历史原因文案
        assertEquals(
            VodSiteIssueCategory.MD5_MISMATCH,
            classifyVodSiteIssue("spider 包 md5 校验失败（包被替换或为加固壳，拒绝加载）"),
        )
    }

    @Test
    fun `md5 一致或未声明时不产生告警`() {
        assertEquals(
            JarMd5Check.Matched,
            checkJarMd5(
                expectedMd5 = "ABCDEF0123456789ABCDEF0123456789",
                actualMd5 = "abcdef0123456789abcdef0123456789",
            ),
        )
        assertEquals(JarMd5Check.NotDeclared, checkJarMd5(expectedMd5 = null, actualMd5 = "abcdef"))
        // 实际 md5 取不到（读文件失败）时按「未声明」处理，不能误判成不符
        assertEquals(JarMd5Check.NotDeclared, checkJarMd5(expectedMd5 = "abcdef", actualMd5 = ""))
    }

    @Test
    fun `只有内容不是 zip dex 才判不可用`() {
        assertTrue(isLoadableSpiderPackage(byteArrayOf(0x50, 0x4B, 0x03, 0x04))) // zip/jar 魔数 PK
        // 裸 dex 魔数 "dex\n035\0"
        assertTrue(isLoadableSpiderPackage(byteArrayOf(0x64, 0x65, 0x78, 0x0A, 0x30, 0x33, 0x35, 0x00)))

        assertFalse(isLoadableSpiderPackage("<!DOCTYPE html>".toByteArray()))
        assertFalse(isLoadableSpiderPackage(ByteArray(0)))
    }
}
