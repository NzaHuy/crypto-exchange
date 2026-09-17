plugins {
    id("crypto.library-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(libs.findLibrary("jackson-databind").get())
    implementation(libs.findLibrary("jackson-datatype-jsr310").get())
}
