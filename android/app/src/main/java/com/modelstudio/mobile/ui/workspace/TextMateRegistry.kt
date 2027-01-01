package com.modelstudio.mobile.ui.workspace

import android.content.Context
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.langs.java.JavaLanguage
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.schemes.SchemeDarcula
import org.eclipse.tm4e.core.registry.IThemeSource

/**
 * Loads bundled offline TextMate grammars and color themes for Sora Editor,
 * falling back cleanly to [JavaLanguage] or [SourceLanguage] when unavailable.
 */
internal object TextMateRegistry {
    @Volatile
    private var initialized = false

    internal val extensionToScope = mapOf(
        "kt" to "source.kotlin",
        "kts" to "source.kotlin",
        "gradle" to "source.kotlin",
        "ts" to "source.ts",
        "tsx" to "source.ts",
        "js" to "source.ts",
        "jsx" to "source.ts",
        "mjs" to "source.ts",
        "cjs" to "source.ts",
        "py" to "source.python",
        "json" to "source.json",
        "yaml" to "source.yaml",
        "yml" to "source.yaml",
        "toml" to "source.yaml",
        "sh" to "source.shell",
        "bash" to "source.shell",
        "zsh" to "source.shell",
        "md" to "text.html.markdown",
        "markdown" to "text.html.markdown",
        "c" to "source.cpp",
        "h" to "source.cpp",
        "cpp" to "source.cpp",
        "cc" to "source.cpp",
        "cxx" to "source.cpp",
        "hpp" to "source.cpp",
        "rs" to "source.rust",
        "go" to "source.go",
        "xml" to "text.xml",
        "html" to "text.xml",
        "htm" to "text.xml",
        "svg" to "text.xml",
        "css" to "source.css",
        "scss" to "source.css",
    )

    private val themeFiles = mapOf(
        "studio-dark" to "textmate/themes/studio-dark.json",
        "studio-light" to "textmate/themes/studio-light.json",
        "tokyo-night" to "textmate/themes/tokyo-night.json",
        "dracula" to "textmate/themes/dracula.json",
    )

    fun scopeForFile(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return extensionToScope[ext]
    }

    fun themeIdForScheme(colorSchemeName: String, isDark: Boolean): String = when (colorSchemeName.trim().lowercase()) {
        "tokyo_night", "tokyo night", "tokyonight" -> "tokyo-night"
        "dracula" -> "dracula"
        "light" -> "studio-light"
        else -> if (isDark) "studio-dark" else "studio-light"
    }

    @Synchronized
    fun ensureInitialized(context: Context): Boolean {
        if (initialized) return true
        return runCatching {
            val appCtx = context.applicationContext
            FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(appCtx.assets))
            val themeRegistry = ThemeRegistry.getInstance()
            for ((themeName, assetPath) in themeFiles) {
                appCtx.assets.open(assetPath).use { stream ->
                    val source = IThemeSource.fromInputStream(stream, assetPath, null)
                    themeRegistry.loadTheme(ThemeModel(source, themeName))
                }
            }
            themeRegistry.setTheme("studio-dark")
            GrammarRegistry.getInstance().loadGrammars("textmate/languages.json")
            initialized = true
            true
        }.getOrDefault(false)
    }

    fun createLanguage(context: Context, fileName: String): Language? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext == "java") return JavaLanguage()
        val scope = scopeForFile(fileName)
        if (scope != null && ensureInitialized(context)) {
            val tm = runCatching { TextMateLanguage.create(scope, true) }.getOrNull()
            if (tm != null) return tm
        }
        return if (ext in sourceExtensions) SourceLanguage(ext) else null
    }

    fun createColorScheme(context: Context, colorSchemeName: String, isDark: Boolean): EditorColorScheme {
        val themeId = themeIdForScheme(colorSchemeName, isDark)
        if (ensureInitialized(context)) {
            val tmScheme = runCatching {
                val registry = ThemeRegistry.getInstance()
                registry.setTheme(themeId)
                TextMateColorScheme.create(registry)
            }.getOrNull()
            if (tmScheme != null) return tmScheme
        }
        return if (isDark) SchemeDarcula() else EditorColorScheme()
    }
}
