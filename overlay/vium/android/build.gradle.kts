plugins {
    id("com.android.library") version "9.4.1"
}

val chromium = layout.projectDirectory.dir("../..")
val securityHeader = "components/security_state/core/security_state.h"
val securityEnumGenerator = "build/android/gyp/java_cpp_enum.py"
val securityEnumsArchive = layout.buildDirectory.file("intermediates/vium/security-state.srcjar")
val securityEnumsSources = layout.buildDirectory.dir("generated/vium/security-state")
val generateSecurityEnums = tasks.register<Exec>("generateSecurityEnums") {
    workingDir(chromium)
    inputs.files(chromium.file(securityHeader), chromium.file(securityEnumGenerator))
    outputs.file(securityEnumsArchive)
    commandLine(
        "python3", securityEnumGenerator, "--srcjar=${securityEnumsArchive.get().asFile}", securityHeader,
    )
    doFirst { securityEnumsArchive.get().asFile.parentFile.mkdirs() }
}
val unpackSecurityEnums = tasks.register<Sync>("unpackSecurityEnums") {
    dependsOn(generateSecurityEnums)
    from(securityEnumsArchive.map { zipTree(it) })
    into(securityEnumsSources)
}
tasks.named("preBuild") { dependsOn(unpackSecurityEnums) }

val loggingSources = layout.buildDirectory.dir("generated/vium/logging")
val prepareLoggingSources = tasks.register<Sync>("prepareLoggingSources") {
    from(chromium.file("base/android/java/src/org/chromium/base/Log.java")) {
        into("org/chromium/base")
    }
    into(loggingSources)
    doLast {
        val config = loggingSources.get().file("org/chromium/build/BuildConfig.java").asFile
        config.parentFile.mkdirs()
        config.writeText(
            """
            package org.chromium.build;

            public final class BuildConfig {
                public static final String LOGTAG_PREFIX = "vium_";
                public static final boolean ENABLE_DEBUG_LOGS = false;
            }
            """.trimIndent(),
        )
    }
}
tasks.named("preBuild") { dependsOn(prepareLoggingSources) }

val findResults = layout.buildDirectory.dir("generated/vium/find-results")
val prepareFindResults = tasks.register<Sync>("prepareFindResults") {
    from(chromium.dir("components/find_in_page/android/java/src")) {
        include("**/FindMatchRectsDetails.java", "**/FindNotificationDetails.java")
    }
    into(findResults)
}
tasks.named("preBuild") { dependsOn(prepareFindResults) }

val sourceDirectories = listOf(
    "chrome/browser/engine/android/java/src",
    "chrome/browser/engine/android/webview/java/src",
    "chrome/browser/android/lifecycle/java/src",
    "components/find_in_page/android/api/java/src",
    "build/android/java/src/org/chromium/build/annotations",
)

android {
    namespace = "org.chromium.chrome.browser.engine"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        minSdk = 29
        testInstrumentationRunner = "org.chromium.chrome.browser.engine.testing.WebViewProviderCheck"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants { variant ->
        val javaSources = checkNotNull(variant.sources.java)
        sourceDirectories.forEach { path ->
            javaSources.addStaticSourceDirectory(chromium.dir(path).asFile.absolutePath)
        }
        javaSources.addStaticSourceDirectory(securityEnumsSources.get().asFile.absolutePath)
        javaSources.addStaticSourceDirectory(loggingSources.get().asFile.absolutePath)
        javaSources.addStaticSourceDirectory(findResults.get().asFile.absolutePath)
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.webkit:webkit:1.18.0")
}
