plugins {
    id("com.android.kotlin.multiplatform.library")
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    `maven-publish`
}

kotlin {
    android {
        androidResources.enable = true
        optimization {
            consumerKeepRules.apply {
                publish = true
                file(rootProject.file("consumer-rules.pro"))
            }
        }
        namespace = "io.github.mothlight.leaks"
        compileSdk = 37
        minSdk = 23
    }
    jvm { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    iosArm64()
    iosSimulatorArm64()
    js { browser(); nodejs() }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser(); nodejs() }
    sourceSets {
        commonMain.dependencies {
            api(project(":mothlight-compose"))
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.12.2")
            implementation("org.jetbrains.compose.material3:material3:1.9.0")
            implementation("org.jetbrains.compose.components:components-resources:1.12.2")
        }
        androidMain {
            kotlin.srcDir("src/sharkMain/kotlin")
            dependencies { api("com.squareup.leakcanary:shark:2.14") }
        }
        jvmMain {
            kotlin.srcDir("src/sharkMain/kotlin")
            dependencies { api("com.squareup.leakcanary:shark:2.14") }
        }
        jvmTest.dependencies { implementation(kotlin("test")) }
    }
}

compose.resources { packageOfResClass = "io.github.mothlight.leaks.resources" }
