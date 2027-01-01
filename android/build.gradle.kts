plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.3.20" apply false
    id("io.gitlab.arturbosch.detekt") version "1.23.8"
    id("com.diffplug.spotless") version "7.0.2"
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    baseline = file("config/detekt/detekt-baseline.xml")
    config.setFrom(files("config/detekt/detekt.yml"))
    source.setFrom(
        files(
            "engine/src/main/kotlin",
            "app/src/main/java",
        )
    )
    parallel = true
}

spotless {
    lineEndings = com.diffplug.spotless.LineEnding.PRESERVE
    kotlin {
        target(
            "engine/src/**/*.kt",
            "app/src/main/java/**/*.kt",
            "app/src/test/java/**/*.kt",
            "app/src/androidTest/java/**/*.kt",
            "benchmark/src/main/java/**/*.kt",
            "app/src/testDebug/java/**/*.kt",
        )
        // Preserve existing Compose layout and imports while adopting stable ktlint rules globally.
        ktlint("1.5.0").editorConfigOverride(
            mapOf("ktlint_standard" to "disabled") +
                listOf("no-trailing-spaces", "no-tabs", "final-newline", "no-unit-return",
                    "no-empty-first-line-in-class-body", "no-blank-line-before-rbrace",
                    "no-blank-line-before-lbrace", "no-consecutive-blank-lines", "no-line-break-after-else",
                    "no-string-template-in-string", "no-single-line-block-comment", "no-empty-file")
                    .associate { "ktlint_standard_$it" to "enabled" }
        )
        trimTrailingWhitespace()
        leadingTabsToSpaces(4)
        endWithNewline()
    }
}
