package com.tiegongji88.autobook

import com.tiegongji88.autobook.model.NodeSnapshot
import com.tiegongji88.autobook.model.PageSnapshot

// ---------------------------------------------------------------------------
// 测试公共辅助：把多行文本变成 NodeSnapshot 树 / 从 resources/autobook 读 fixture。
// 之所以走文件而不是把文本硬编码进测试：fixture 是回归资产，之后调规则时
// 改文件就能重放真实页面文本，不用动测试代码。
// ---------------------------------------------------------------------------

const val WECHAT_PKG = "com.tencent.mm"
const val ALIPAY_PKG = "com.eg.android.AlipayGphone"

/** 每行一个普通节点（无 contentDescription、非密码）。 */
fun linesToNodes(lines: List<String>): List<NodeSnapshot> = lines.map {
    NodeSnapshot(
        text = it,
        contentDescription = null,
        className = null,
        viewId = null,
        isPassword = false,
        children = emptyList(),
    )
}

fun node(text: String? = null, desc: String? = null, isPassword: Boolean = false, children: List<NodeSnapshot> = emptyList()) =
    NodeSnapshot(text = text, contentDescription = desc, className = null, viewId = null, isPassword = isPassword, children = children)

/** 读 autobook/<name> fixture 原文（防 BOM 干扰）。 */
fun loadFixture(name: String): String {
    val stream = checkNotNull(FixtureAssets::class.java.classLoader?.getResourceAsStream("autobook/$name")) {
        "fixture 不存在: autobook/$name"
    }
    return stream.bufferedReader().readText().removePrefix("\uFEFF")
}

/** 把 fixture 按行转成 NodeSnapshot 树，组装成 PageSnapshot。 */
fun fixturePage(name: String, pkg: String, windowClass: String? = null, capturedAt: Long = 1_760_000_000_000L): PageSnapshot {
    val lines = loadFixture(name).split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    return PageSnapshot(pkg, windowClass, linesToNodes(lines), capturedAt)
}

/** 仅用于拿 classLoader 读 resources/autobook 下的 fixture。 */
private object FixtureAssets

/** 断言 suspend 块抛 BillParseException（runTest 里不能再嵌 runTest，所以单独写个 helper）。 */
suspend fun expectBillParseFailure(block: suspend () -> Unit) {
    val error = runCatching { block() }.exceptionOrNull()
    if (error !is com.tiegongji88.autobook.parse.BillParseException) {
        throw AssertionError("expected BillParseException but was $error", error)
    }
}
