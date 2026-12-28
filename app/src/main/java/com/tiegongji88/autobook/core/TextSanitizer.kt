package com.tiegongji88.autobook.core

import com.tiegongji88.autobook.model.NodeSnapshot
import com.tiegongji88.autobook.model.RuleConfig
import java.text.Normalizer

/**
 * 文本清洗（文档 6.3）。为什么单独成 object：无障碍节点树里的噪声（导航按钮、
 * 重复行、全角字符）必须在进解析器之前处理掉，否则场景误判和重复弹窗都会变多。
 */
object TextSanitizer {

    /**
     * 单行规范化：NFKC（全角数字/￥转半角）→ 按空白切段 → 折叠为单空格 → trim。
     * 注意 NFKC 会把 U+FFE5（全角￥）归一成 U+00A5（¥），金额正则两种都认。
     */
    fun normalizeLine(raw: String): String {
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        return nfkc.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * 递归收集 text 与 contentDescription，规范化后保序去重。
     * isPassword == true 的节点整棵子树跳过——密码绝不能进清洗文本（更不进日志）。
     * 单独暴露它，是为了让流水线区分「EMPTY_TEXT（真没内容）」和「TEXT_TOO_SHORT（有内容但太短）」。
     */
    fun collectLines(nodes: List<NodeSnapshot>): List<String> {
        val out = mutableListOf<String>()
        val seen = HashSet<String>()
        fun visit(node: NodeSnapshot) {
            if (node.isPassword) return
            for (raw in listOf(node.text, node.contentDescription)) {
                if (raw != null) {
                    val line = normalizeLine(raw)
                    // 去空白后非空才收；相同规范化行只保留第一次
                    if (line.isNotEmpty() && seen.add(line)) out += line
                }
            }
            for (child in node.children) visit(child)
        }
        for (node in nodes) visit(node)
        return out
    }

    /**
     * 完整清洗：收集 → 导航词整行精确过滤 → 保序去重 → \n 拼接 → 截断 → 最短长度校验。
     * 截断优先按行进行，避免把一行金额拦腰截断；只有单行本身超长才硬截。
     * 结果少于 minTextChars 返回空串，调用方据此忽略本次事件。
     */
    fun sanitize(nodes: List<NodeSnapshot>, rules: RuleConfig = RuleConfig()): String {
        val navWords = rules.navigationWords.map { normalizeLine(it) }.toSet()
        val lines = collectLines(nodes).filterNot { it in navWords }

        val sb = StringBuilder()
        for (line in lines) {
            // 单行超长：硬截这一行后停止（后面的行只会更长或无意义）
            if (line.length > rules.maxTextChars) {
                if (sb.isEmpty()) sb.append(line, 0, rules.maxTextChars)
                break
            }
            val projected = if (sb.isEmpty()) line.length else sb.length + 1 + line.length
            if (projected > rules.maxTextChars) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        return if (sb.length < rules.minTextChars) "" else sb.toString()
    }
}