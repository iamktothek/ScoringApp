plugins {
    kotlin("jvm")
}

dependencies {
    api(project(":core"))
    // The OpenCV Java API. On Android the app supplies the same classes via org.opencv:opencv,
    // so this is compile-only. Tests run on the desktop build, which bundles Linux/Mac/Windows natives.
    compileOnly("org.openpnp:opencv:4.9.0-0")
    testImplementation("org.openpnp:opencv:4.9.0-0")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}
