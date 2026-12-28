package com.tiegongji88.ai

/**
 * 通用视觉分块器：只根据 OCR 坐标和“这一行是否像金额”的机械证据，
 * 把整页切成适合小模型逐块阅读的视觉单元。
 *
 * 它不识别支付关键词、不判断店铺/日期/方向，也不替模型选字段；
 * 所有语义选择仍由 [ScreenshotAiParser] 交给本地模型完成。
 */
object ScreenshotLayoutPlanner {

    private const val RAW_BLOCK_GAP_FACTOR = 2.0f
    private const val MERGE_AMOUNT_BLOCK_GAP_FACTOR = 2.3f
    private const val PREPEND_SMALL_BLOCK_GAP_FACTOR = 3.2f
    private const val MAX_PREPEND_LINES = 7

    /**
     * 返回按阅读顺序排列的候选视觉单元。每个单元会单独交给模型，
     * 模型若认为不是订单就返回空字段，由校验器机械拒绝。
     */
    fun plan(lines: List<AiOcrLine>): List<List<AiOcrLine>> {
        if (lines.isEmpty()) return emptyList()
        val ordered = lines.sortedWith(
            compareBy<AiOcrLine> { it.top }
                .thenBy { it.left }
                .thenBy { it.bottom }
                .thenBy { it.right }
                .thenBy { it.id },
        )
        val medianHeight = ordered
            .map { (it.bottom - it.top).coerceAtLeast(1f) }
            .sorted()[ordered.size / 2]

        // 1) 先按明显的垂直空白切成原始视觉块（支付卡片、列表行、详情区块）。
        val rawBlocks = ArrayList<MutableList<AiOcrLine>>()
        var current = mutableListOf(ordered.first())
        for (i in 1 until ordered.size) {
            val line = ordered[i]
            val gap = line.top - current.last().bottom
            if (gap > medianHeight * RAW_BLOCK_GAP_FACTOR) {
                rawBlocks += current
                current = mutableListOf(line)
            } else {
                current += line
            }
        }
        rawBlocks += current

        // 2) 相邻且都含金额候选、间距很近的块属于同一笔详情（实付 + 订单金额/立减）。
        //    列表行间距通常更大，不会被合并；这样 8 行账单仍是一行一笔。
        val groups = ArrayList<MutableList<AiOcrLine>>()
        for (block in rawBlocks) {
            val blockHasAmount = block.any { AiResponseValidator.hasAmountCandidate(it.text) }
            if (groups.isNotEmpty()) {
                val prev = groups.last()
                val prevHasAmount = prev.any { AiResponseValidator.hasAmountCandidate(it.text) }
                val gap = block.first().top - prev.last().bottom
                if (blockHasAmount && prevHasAmount && gap <= medianHeight * MERGE_AMOUNT_BLOCK_GAP_FACTOR) {
                    prev.addAll(block)
                    continue
                }
            }
            groups += block.toMutableList()
        }

        // 3) 若金额块紧跟在“只有店名/logo、没有金额”的小块后面，把它拼上，
        //    让模型一次看到“店名 + 金额”；超过 7 行或距离太远则不拼，避免吞掉页眉。
        val units = ArrayList<List<AiOcrLine>>()
        for (index in groups.indices) {
            val block = groups[index]
            if (!block.any { AiResponseValidator.hasAmountCandidate(it.text) }) continue
            var unit = block.toList()
            if (index > 0) {
                val prev = groups[index - 1]
                val prevHasAmount = prev.any { AiResponseValidator.hasAmountCandidate(it.text) }
                val gap = block.first().top - prev.last().bottom
                if (!prevHasAmount &&
                    prev.size + block.size <= MAX_PREPEND_LINES &&
                    gap <= medianHeight * PREPEND_SMALL_BLOCK_GAP_FACTOR
                ) {
                    unit = prev + block
                }
            }
            units += unit
        }
        return units
    }
}
