package com.tiegongji.data.rules

import android.content.Context
import com.tiegongji.domain.parse.RuleSet
import org.json.JSONObject

/**
 * 规则文件加载器。assets/rules/rules.json 是全部解析知识的来源。
 * 第一次解析时才读，避免拖慢冷启动（技术方案 10.2）。
 */
class RulesLoader(private val context: Context) {

    @Volatile
    private var cached: RuleSet? = null

    @Volatile
    private var loadError: String? = null

    fun rules(): RuleSet {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val json = context.assets.open("rules/rules.json")
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val parsed = RuleSet.fromJson(JSONObject(json))
            cached = parsed
            return parsed
        }
    }

    fun version(): Int = cached?.version ?: -1

    fun lastError(): String? = loadError
}
