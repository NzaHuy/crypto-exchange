plugins {
    base
    id("com.diffplug.spotless")
}

spotless {
    kotlinGradle {
        target("*.gradle.kts", "*/*.gradle.kts", "buildSrc/*.gradle.kts", "buildSrc/src/**/*.gradle.kts")
        ktlint()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

tasks.register<Exec>("installGitHooks") {
    description = "Configures git to run hooks directly from config/hooks directory."
    group = "verification"
    commandLine("git", "config", "core.hooksPath", "config/hooks")
    doLast {
        println("\u001B[32m[git-hooks] Successfully configured git to run hooks directly from config/hooks\u001B[0m")
    }
}
