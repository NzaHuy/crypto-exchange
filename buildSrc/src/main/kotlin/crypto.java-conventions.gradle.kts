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
        include("**/*IT.class", "**/*Test.class", "**/*Tests.class")
        shouldRunAfter(tasks.named("test"))
        testLogging {
            events("passed", "skipped", "failed")
        }
        systemProperty("api.version", "1.44")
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
        classDirectories.setFrom(jacocoClassDirectories)
        violationRules {
            rule {
                val minCoverage = "0.90".toBigDecimal()
                listOf("LINE", "INSTRUCTION").forEach { counterName ->
                    limit {
                        counter = counterName
                        value = "COVEREDRATIO"
                        minimum = minCoverage
                    }
                }
            }
        }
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
    "testImplementation"(libs.findBundle("testing").get())
}
