import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// Live tests (read-only, against a real server) run only with -Plive=true -PserverUrl=<address>.
tasks.test {
    systemProperty("live", providers.gradleProperty("live").getOrElse("false"))
    providers.gradleProperty("serverUrl").orNull?.let { systemProperty("serverUrl", it) }
    providers.gradleProperty("transfer").orNull?.let { systemProperty("transfer", it) } // TransferLikeServerTest
    testLogging { showStandardStreams = true }
}

dependencies {
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.datetime)
    testImplementation(libs.junit)
}
