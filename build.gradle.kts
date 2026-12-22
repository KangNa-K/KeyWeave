plugins {
    id("com.android.application") version "9.3.2" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.10" apply false
}

// Use the verified output location for this checkout on macOS. This also gives
// each checkout its own build outputs when the sources are under a Unicode path.
if (rootDir.absolutePath.any { it.code > 127 }) {
    val checkout = java.util.UUID.nameUUIDFromBytes(rootDir.canonicalPath.encodeToByteArray())
    val outputRoot = gradle.gradleUserHomeDir.resolve("keyweave-build/$checkout")
    layout.buildDirectory.set(outputRoot.resolve("root"))
    subprojects { layout.buildDirectory.set(outputRoot.resolve(name)) }
}
