plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(libs.findLibrary("spring-boot-gradle-plugin").get())
    implementation(libs.findLibrary("spring-dependency-management-plugin").get())
    implementation(libs.findLibrary("spotbugs-gradle-plugin").get())
    implementation(libs.findLibrary("spotless-gradle-plugin").get())
}
