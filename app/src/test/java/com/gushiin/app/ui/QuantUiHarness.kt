package com.gushiin.app.ui

import com.gushiin.app.data.Api
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.File

/**
 * 电脑上跑量化界面用：把对 i.gushi.in / 东方财富 / 腾讯的请求换成存下来的真实返回。
 * live1116 目录是 2026-11-16 从网站抓的游客返回（代码和名称全被打成 ******）。
 */
object QuantUiHarness {
    val seen = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun res(path: String): String? =
        QuantUiHarness::class.java.classLoader!!.getResource(path)?.readText()

    /** overrides：action（或 action:参数值）→ 返回正文，优先于文件 */
    fun install(dir: String = "quant/live1116", overrides: Map<String, String> = emptyMap()) {
        seen.clear()
        Api.testResponder = { req -> respond(req, dir, overrides) }
    }

    fun uninstall() { Api.testResponder = null; pages.clear() }

    /** 社区网站的页面：路径（可带查询串）→ HTML */
    val pages = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun respond(req: Request, dir: String, overrides: Map<String, String>): Response {
        val u = req.url
        seen += u.toString()
        val body: String = if (u.host == "i.gushi.in" && u.encodedPath.endsWith("/api.php")) {
            val action = u.queryParameter("action") ?: ""
            val fid = u.queryParameter("factor_id")
            val key = if (action == "factor-stocks") "$action:$fid" else action
            overrides[key] ?: overrides[action] ?: when (action) {
                "factor-stocks" -> res("$dir/fs_$fid.json")
                "chart-data" -> res("$dir/chart-daily.json")
                "chart-stock-search" -> res("$dir/search.json")
                else -> res("$dir/$action.json")
            } ?: """{"code":404,"msg":"测试里没有 $action 的数据","result":null}"""
        } else when {
            u.host.endsWith("eastmoney.com") -> when {
                u.queryParameter("reportName") == "RPT_F10_CORETHEME_BOARDTYPE" -> res("stockinfo/themes.json")
                u.queryParameter("reportName") == "RPT_F10_BASIC_ORGINFO" -> res("stockinfo/basic.json")
                u.host.startsWith("np-listapi") -> res("stockinfo/news.json")
                u.host.startsWith("search-api") -> res("stockinfo/qa.txt")
                else -> null
            } ?: "{}"
            u.host.endsWith("gtimg.cn") || u.host.endsWith("qq.com") ->
                if (u.toString().contains("minute")) res("quant/chart/000001/tx_minute.txt") ?: "{}" else res("quant/chart/000001/tx_daily.txt") ?: "{}"
            u.host.endsWith("gushi.in") -> pages[u.encodedPath + (u.query?.let { "?$it" } ?: "")] ?: pages[u.encodedPath]
                ?: return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                    .body("<html><title>404</title></html>".toResponseBody("text/html".toMediaType())).build()
            else -> "{}"
        }
        return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType())).build()
    }

    /** 把游客数据里打码的代码和名称换成不重复的值，模拟会员看到的列表 */
    fun unmasked(json: String): String {
        var i = 0
        return Regex("\"stock_code\":\"\\*+\",\"stock_name\":\"\\*+\"").replace(json) {
            i++; "\"stock_code\":\"6000%02d\",\"stock_name\":\"测试股%02d\"".format(i, i)
        }
    }

    fun read(path: String) = res(path)!!

    fun resetState() {
        QuantState.me.value = null; QuantState.meError.value = null
        QuantState.section.intValue = 0
        QuantState.dates.clear(); QuantState.date.value = null
        QuantState.factors.clear(); QuantState.counts.clear()
        QuantState.selected.value = null
        QuantState.loading.value = false; QuantState.error.value = null
        QuantState.filter.clear(); QuantState.resonanceFilter.clear()
        QuantState.watch.clear()
        QuantState.autoNote.value = null; QuantState.autoBusy.value = false
        com.gushiin.app.data.QuantGate.reset()
    }
}
