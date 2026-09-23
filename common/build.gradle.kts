plugins {
    id("crypto.library-conventions")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

dependencies {
    api(libs.findLibrary("jakarta-validation").get())
    api(libs.findLibrary("jackson-databind").get())
    api(libs.findLibrary("jackson-datatype-jsr310").get())
}
