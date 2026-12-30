package top.yogiczy.mytv.ui.screens.leanback.main.components

/**
 * 直播手动切线路的顺序计算（纯函数，可单测）
 *
 * 背景：左右键原先按「线路原始下标 ±1」切线路，而线路列表的实际可用顺序是健康分排序
 * （[top.yogiczy.mytv.data.repositories.iptv.IptvHealthRepository.orderUrlIndices]），
 * 结果手动切线经常把用户带到已经沉底的坏线路上。这里统一改成在健康分序上前后移动。
 */
internal object LiveLineOrder {

    /**
     * 在健康分序 [order] 上，从 [currentIdx] 出发按 [step] 方向找下一条可手动切换的线路
     *
     * 规则：
     * 1. 跳过已沉底（健康分低于阈值）的线路：手动切线也不该把用户带到已知坏线路上；
     * 2. 到头后环绕（保持原有「两端可循环」的手感），但一整圈都没有可用线路时返回 null；
     * 3. 顺序里找不到当前线路、或只有一条线路时返回 null，由上层给出明确提示。
     *
     * @param isSunk 判断某个线路下标是否已沉底（由调用方注入，保持本文件无 Android 依赖）
     */
    fun neighbor(
        order: List<Int>,
        currentIdx: Int,
        step: Int,
        isSunk: (Int) -> Boolean,
    ): Int? {
        if (order.size <= 1 || step == 0) return null

        val startPos = order.indexOf(currentIdx)
        if (startPos < 0) return null

        val size = order.size
        // 最多绕一整圈：全部沉底时返回 null，而不是停在坏线路上
        for (offset in 1..size) {
            val pos = ((startPos + step * offset) % size + size) % size
            val idx = order[pos]
            if (idx == currentIdx) continue
            if (!isSunk(idx)) return idx
        }
        return null
    }

    /**
     * 线路在健康分序中的展示序号（从 1 开始）；顺序里找不到时回落到原始下标 + 1
     * 用于「线路 X/Y」提示：健康分排序后，原始下标已经不能代表「当前是第几路」。
     */
    fun displayPosition(order: List<Int>, currentIdx: Int): Int =
        order.indexOf(currentIdx).takeIf { it >= 0 }?.plus(1) ?: (currentIdx + 1)
}
