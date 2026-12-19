package com.gushiin.app.chart

import org.json.JSONObject
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * 用和手机同一份 chart 包代码，把网页当时用的同一份数据渲染成 PNG，并和网页画布拼成左右对比图。
 * 用法：Render <数据目录 cmp/> <app 根目录> <输出目录> code...
 * 数据目录里每只股票有 web_daily_200.json web_minute_200.json tx_daily.txt tx_minute.txt web_daily.png web_minute.png
 */
fun main(args: Array<String>) {
    val cmp = File(args[0]); val app = File(args[1]); val out = File(args[2]); out.mkdirs()
    val markers = AwtGfx.markers(app)
    val report = StringBuilder()
    for (code in args.drop(3)) {
        val dir = File(cmp, code)
        fun res(n: String) = File(dir, n).readText()
        fun result(b: String) = JSONObject(b).optJSONObject("result") ?: JSONObject()
        val server = ChartData.parseDaily(result(res("web_daily_200.json")))
        val t = ChartData.parseTencentDaily(JSONObject(res("tx_daily.txt")), code, server.rows)
        val merged = ChartData.mergeDailyData(server, t)
        val d = merged.copy(rows = ChartData.fillMa(merged.rows))
        val vp = DailyViewport.initial(d.rows)
        val rows = d.rows.subList(vp.start, vp.end + 1)
        val layout = DailyLayout.of(362f, d.rows.any { it.capital != null })
        val g = AwtGfx(layout.width, layout.height, 2f, markers)
        DailyRenderer.draw(g, d, rows, layout, false)
        g.save(File(out, "app_daily_$code.png"))

        val m = ChartData.mergeMinuteData(ChartData.parseMinute(result(res("web_minute_200.json"))), ChartData.parseTencentMinute(JSONObject(res("tx_minute.txt")), code))
        // 网页分时画布的像素宽是 378（clientWidth 362），按它的像素宽画才能逐像素比
        val mw = runCatching { javax.imageio.ImageIO.read(File(dir, "web_minute.png")).width / 2f }.getOrDefault(362f)
        val gm = AwtGfx(mw, MinuteRenderer.HEIGHT, 2f)
        MinuteRenderer.draw(gm, m, mw, false)
        gm.save(File(out, "app_minute_$code.png"))

        val name = d.stock.name.ifBlank { code }
        side(File(dir, "web_daily.png"), g.image, "$name $code 日线", File(out, "cmp_daily_$code.png"))
        side(File(dir, "web_minute.png"), gm.image, "$name $code 分时", File(out, "cmp_minute_$code.png"))
        val sig = rows.count { it.buy } to rows.count { it.sell }
        report.append("$code $name 日线 ${rows.first().date}~${rows.last().date} ${rows.size} 根，买 ${sig.first} 卖 ${sig.second} 2炮 ${rows.count { it.boom2 }} ★ ${rows.count { it.fiveStarBuy }} 强势启动 ${rows.count { it.strongStart }}；分时 ${m.rows.size} 分钟\n")
        if (pixelDiff(File(dir, "web_daily.png"), g.image) != null) report.append("  日线像素差异 ${"%.1f".format(pixelDiff(File(dir, "web_daily.png"), g.image)!! * 100)}%\n")
        if (pixelDiff(File(dir, "web_minute.png"), gm.image) != null) report.append("  分时像素差异 ${"%.1f".format(pixelDiff(File(dir, "web_minute.png"), gm.image)!! * 100)}%\n")
    }
    File(out, "report.txt").writeText(report.toString())
    print(report)
}

/** 两张同尺寸的图里，颜色差异明显（任一通道差 > 48）的像素占比 */
fun pixelDiff(webFile: File, app: BufferedImage): Double? {
    if (!webFile.exists()) return null
    val w = ImageIO.read(webFile)
    if (w.width != app.width || w.height != app.height) return null
    var diff = 0L
    for (y in 0 until w.height) for (x in 0 until w.width) {
        val a = w.getRGB(x, y); val b = app.getRGB(x, y)
        fun ch(v: Int, s: Int) = (v shr s) and 255
        // 网页画布是透明底，按白底合成
        fun flat(v: Int, s: Int): Int { val al = (v ushr 24) / 255.0; return (ch(v, s) * al + 255 * (1 - al)).toInt() }
        if (listOf(16, 8, 0).any { kotlin.math.abs(flat(a, it) - flat(b, it)) > 48 }) diff++
    }
    return diff.toDouble() / (w.width.toLong() * w.height)
}

fun side(webFile: File, app: BufferedImage, title: String, out: File) {
    val web = if (webFile.exists()) ImageIO.read(webFile) else null
    val gap = 24; val head = 56
    val ww = web?.width ?: app.width
    val h = maxOf(web?.height ?: 0, app.height) + head
    val img = BufferedImage(ww + gap + app.width, h, BufferedImage.TYPE_INT_RGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Color.WHITE; g.fillRect(0, 0, img.width, img.height)
    g.color = Color(0xEE, 0xEE, 0xEE); g.fillRect(ww, 0, gap, h)
    g.color = Color(0x33, 0x33, 0x33); g.font = Font("WenQuanYi Zen Hei", Font.BOLD, 26)
    g.drawString("网页 · $title", 12, 38); g.drawString("App 2.1.12 · $title", ww + gap + 12, 38)
    if (web != null) g.drawImage(web, 0, head, null)
    g.drawImage(app, ww + gap, head, null)
    g.dispose(); ImageIO.write(img, "png", out)
}
