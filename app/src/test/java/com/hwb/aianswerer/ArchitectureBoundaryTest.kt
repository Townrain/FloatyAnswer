package com.hwb.aianswerer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 架构边界回归守卫（源码级静态断言）：
 * 在单 `:app` 模块下以零构建成本锁住核心分层与安全边界，防止后续改动出现回退：
 * 1. `ui/` 层禁止直接 `import okhttp3`，所有网络与诊断请求必须经由 `api/` 或 `providers/` 统一复用客户端与安全策略
 * 2. 低层领域包（`config/`、`capture/`、`api/`、`providers/`、`models/`、`mcp/`）禁止反向 `import com.hwb.aianswerer.ui.`
 * 3. 三处二级详情页缺失目标时必须通过 `LaunchedEffect` 触发 `onBack()`，不得在组合体内同步直接调用
 */
class ArchitectureBoundaryTest {

    private fun mainRoot(): File {
        val candidates = listOf(
            "src/main/java/com/hwb/aianswerer",
            "app/src/main/java/com/hwb/aianswerer"
        )
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("找不到源码根目录 (尝试过 $candidates)")
    }

    private fun kotlinFilesUnder(relativeDir: String): List<File> {
        val dir = File(mainRoot(), relativeDir)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    }

    private fun File.relativeToMain(): String =
        relativeTo(mainRoot()).path.replace('\\', '/')

    @Test
    fun `ui layer must not import okhttp3 directly`() {
        val importOkHttp = Regex("""^\s*import\s+okhttp3\.""", RegexOption.MULTILINE)
        val violations = kotlinFilesUnder("ui").filter { file ->
            importOkHttp.containsMatchIn(file.readText())
        }.map { it.relativeToMain() }

        assertTrue(
            "UI 层禁止直接 import okhttp3（请下沉至 api/ 或 providers/ 复用共享客户端）: $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun `lower domain packages must not import ui package`() {
        val importUi = Regex("""^\s*import\s+com\.hwb\.aianswerer\.ui\.""", RegexOption.MULTILINE)
        val lowerPackages = listOf("config", "capture", "api", "providers", "models", "mcp", "bank")
        val violations = lowerPackages.flatMap { pkg ->
            kotlinFilesUnder(pkg).mapNotNull { file ->
                val matches = importUi.findAll(file.readText()).map { it.value.trim() }.toList()
                if (matches.isEmpty()) null else "${file.relativeToMain()} -> $matches"
            }
        }

        assertTrue(
            "低层领域包禁止反向依赖 ui 包: $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun `detail subpages must not invoke onBack synchronously inside null guard`() {
        val syncBackInNullGuard = Regex(
            """if\s*\(\s*\w+\s*==\s*null\s*\)\s*\{\s*onBack\s*\(\s*\)""",
            setOf(RegexOption.MULTILINE)
        )
        val subpages = listOf(
            "ui/pages/models/ProviderDetailPage.kt",
            "ui/pages/extensions/SearchProviderDetailPage.kt",
            "ui/pages/extensions/McpServerDetailPage.kt",
            "ui/pages/extensions/LocalBankDetailPage.kt",
            "ui/pages/extensions/AsrDetailPage.kt"
        )
        val violations = subpages.filter { rel ->
            val file = File(mainRoot(), rel)
            file.isFile && syncBackInNullGuard.containsMatchIn(file.readText())
        }

        assertTrue(
            "详情子页空值兜底必须使用 LaunchedEffect(...) { onBack() }，禁止组合期直接调 onBack(): $violations",
            violations.isEmpty()
        )
    }

    @Test
    fun `main sources and string resources must not contain emoji characters`() {
        val projectMain = requireNotNull(
            mainRoot().parentFile?.parentFile?.parentFile?.parentFile
        ) { "找不到 src/main 目录" }
        val escapeEmoji = Regex("""\\u([dD][89a-fA-F][0-9a-fA-F]{2}|26[0-9a-fA-F]{2}|2705|23[fF]3|[fF][eE]0[fF])""")
        val violations = mutableListOf<String>()
        projectMain.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    val hasLiteralEmoji = line.codePoints().anyMatch { cp ->
                        cp in 0x1F000..0x1FAFF ||
                            cp in 0x2600..0x26FF ||
                            cp == 0xFE0F ||
                            cp == 0x200D ||
                            cp == 0x20E3 ||
                            cp == 0x23F3 ||
                            cp == 0x2705
                    }
                    if (hasLiteralEmoji || escapeEmoji.containsMatchIn(line)) {
                        val rel = file.relativeTo(projectMain).path.replace('\\', '/')
                        violations += "$rel:${idx + 1}"
                    }
                }
            }

        assertTrue(
            "主源码与字符串资源禁止包含 Emoji 表情: $violations",
            violations.isEmpty()
        )
    }
}
