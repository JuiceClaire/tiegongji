package com.tiegongji88.autobook.service

import android.view.accessibility.AccessibilityNodeInfo
import com.tiegongji88.autobook.model.NodeSnapshot
import com.tiegongji88.autobook.model.PageSnapshot

/**
 * 无障碍节点树 → 纯数据快照（只读，不 performAction、不点击、不滚动）。
 *
 * 限制深度 ≤ 30、节点数 ≤ 600：无障碍回调必须快，后续解析全部在协程里做。
 * isPassword 节点整棵子树直接丢弃：密码、验证码绝不进入快照与后续文本。
 */
object SnapshotAdapter {

    const val MAX_DEPTH = 30
    const val MAX_NODES = 600

    fun capture(
        root: AccessibilityNodeInfo,
        packageName: String,
        windowClass: String?,
        capturedAt: Long,
    ): PageSnapshot {
        val budget = intArrayOf(MAX_NODES)
        val top = convert(root, 0, budget)
        return PageSnapshot(
            packageName = packageName,
            windowClass = windowClass,
            nodes = if (top != null) listOf(top) else emptyList(),
            capturedAt = capturedAt,
        )
    }

    private fun convert(node: AccessibilityNodeInfo, depth: Int, budget: IntArray): NodeSnapshot? {
        if (depth > MAX_DEPTH || budget[0] <= 0) return null
        budget[0]--

        val isPassword = runCatching { node.isPassword }.getOrDefault(false)
        if (isPassword) {
            // 密码节点只留一个标记，不带任何文本；TextSanitizer 也会跳过它。
            return NodeSnapshot(
                text = null,
                contentDescription = null,
                className = null,
                viewId = null,
                isPassword = true,
                children = emptyList(),
            )
        }

        val children = ArrayList<NodeSnapshot>()
        if (depth < MAX_DEPTH && budget[0] > 0) {
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                if (budget[0] <= 0) break
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                convert(child, depth + 1, budget)?.let { children += it }
            }
        }

        return NodeSnapshot(
            text = runCatching { node.text?.toString() }.getOrNull(),
            contentDescription = runCatching { node.contentDescription?.toString() }.getOrNull(),
            className = runCatching { node.className?.toString() }.getOrNull(),
            viewId = runCatching { node.viewIdResourceName }.getOrNull(),
            isPassword = false,
            children = children,
        )
    }
}