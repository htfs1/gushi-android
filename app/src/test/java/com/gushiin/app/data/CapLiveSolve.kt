package com.gushiin.app.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * 线上对照用，平时跳过：只有设了 CAP_LIVE_DIR 才跑。
 * test/cap-live.js 先匹名要题、在桌面 Chromium 里跑检测脚本，写出 challenge.json；
 * 这里用 App 的 Kotlin 代码解题，写出 solutions.json；再由 cap-live.js 拿去 redeem。
 */
class CapLiveSolve {
    @Test fun solveLiveChallenge() {
        val dir = System.getenv("CAP_LIVE_DIR")
        assumeTrue(dir != null)
        val ch = CapProtocol.parseChallenge(File(dir, "challenge.json").readText())
        val t0 = System.nanoTime()
        val sol = CapProtocol.solveAll(CapProtocol.puzzles(ch.token, ch.c, ch.s, ch.d), Runtime.getRuntime().availableProcessors().coerceIn(1, 8))
        val ms = (System.nanoTime() - t0) / 1_000_000
        val out = JSONObject().put("solutions", JSONArray(sol.toList())).put("ms", ms).put("c", ch.c)
        // 验证脚本解压也走 App 的代码
        ch.instrumentation?.let { out.put("instrLen", CapProtocol.inflateInstr(it).length) }
        File(dir, "solutions.json").writeText(out.toString())
    }
}
