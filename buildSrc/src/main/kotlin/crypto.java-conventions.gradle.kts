plugins {
    java
    checkstyle
    jacoco
    id("com.github.spotbugs")
    id("com.diffplug.spotless")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters"))
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("passed", "skipped", "failed")
    }
}

val integrationTestSourceSet =
    sourceSets.create("integrationTest") {
        compileClasspath += sourceSets["main"].output
        runtimeClasspath += output + compileClasspath
    }

configurations["integrationTestImplementation"].extendsFrom(configurations["testImplementation"])
configurations["integrationTestRuntimeOnly"].extendsFrom(configurations["testRuntimeOnly"])

val integrationTest =
    tasks.register<Test>("integrationTest") {
        description = "Runs integration tests."
        group = "verification"
        testClassesDirs = integrationTestSourceSet.output.classesDirs
        classpath = integrationTestSourceSet.runtimeClasspath
        useJUnitPlatform()
        shouldRunAfter(tasks.named("test"))
        testLogging {
            events("passed", "skipped", "failed")
        }
    }

val jacocoExclusions =
    listOf(
        "**/config/**",
        "**/dto/**",
        "**/model/**",
        "**/entity/**",
        "**/exception/**",
        "**/constant/**",
        "**/*Application.*",
    )

jacoco {
    toolVersion = libs.findVersion("jacoco").get().requiredVersion
}

val jacocoClassDirectories =
    sourceSets["main"].output.classesDirs.asFileTree.matching {
        exclude(jacocoExclusions)
    }

// Configurable coverage thresholds (defaults to 0.00 during bootstrap; override via -PjacocoMinCoverage or gradle.properties)
val jacocoMinCoverage = (project.findProperty("jacocoMinCoverage") as? String)?.toBigDecimal() ?: "0.00".toBigDecimal()
val jacocoMinBranchCoverage = (project.findProperty("jacocoMinBranchCoverage") as? String)?.toBigDecimal() ?: "0.00".toBigDecimal()

val jacocoTestReport =
    tasks.named<JacocoReport>("jacocoTestReport") {
        dependsOn(tasks.named("test"))
        reports {
            xml.required.set(true)
            html.required.set(true)
            csv.required.set(false)
        }
        classDirectories.setFrom(jacocoClassDirectories)
    }

val jacocoTestCoverageVerification =
    tasks.named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
        dependsOn(tasks.named("test"))
        violationRules {
            rule {
                element = "BUNDLE"
                limit {
                    counter = "LINE"
                    value = "COVEREDRATIO"
                    minimum = jacocoMinCoverage
                }
                limit {
                    counter = "BRANCH"
                    value = "COVEREDRATIO"
                    minimum = jacocoMinBranchCoverage
                }
            }
        }
        classDirectories.setFrom(jacocoClassDirectories)
    }

tasks.named("check") {
    dependsOn(integrationTest)
    dependsOn(jacocoTestReport)
    dependsOn(jacocoTestCoverageVerification)
}

spotless {
    java {
        googleJavaFormat(libs.findVersion("googleJavaFormat").get().requiredVersion).aosp()
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
}

checkstyle {
    toolVersion = libs.findVersion("checkstyle").get().requiredVersion
    configFile = rootProject.file("config/checkstyle/checkstyle.xml")
    isIgnoreFailures = false
    maxWarnings = 0
}

spotbugs {
    ignoreFailures.set(false)
    effort.set(com.github.spotbugs.snom.Effort.DEFAULT)
}

tasks.withType<com.github.spotbugs.snom.SpotBugsTask>().configureEach {
    reports.create("html") {
        required.set(true)
    }
    reports.create("xml") {
        required.set(false)
    }
}

dependencies {
    "compileOnly"(libs.findLibrary("lombok").get())
    "annotationProcessor"(libs.findLibrary("lombok").get())
    "testCompileOnly"(libs.findLibrary("lombok").get())
    "testAnnotationProcessor"(libs.findLibrary("lombok").get())
    "testImplementation"(libs.findBundle("testing").get())
}
