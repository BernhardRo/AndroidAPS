plugins {
    id("kmp-android-library")
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.metro)
}

kotlin {
    android {
        namespace = "app.aaps.plugins.assistant"
        androidResources { enable = true }
        withHostTest {}
    }

    sourceSets {
        androidMain {
            dependencies {
                implementation(project(":core:data"))
                implementation(project(":core:interfaces"))
                implementation(project(":core:keys"))
                implementation(project(":core:ui"))
                implementation(libs.androidx.activity.compose)
                implementation(libs.androidx.browser)
                implementation(libs.jetbrains.compose.foundation)
                implementation(libs.jetbrains.compose.material.icons.extended)
                implementation(libs.jetbrains.compose.material3)
                implementation(libs.jetbrains.compose.ui)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.com.squareup.okhttp3.okhttp)
            }
        }
        getByName("androidHostTest") {
            dependencies {
                implementation(libs.org.junit.jupiter)
            implementation(libs.org.mockito.kotlin)
                runtimeOnly(libs.org.junit.platform.launcher)
                implementation(libs.org.json.android)
            }
        }
    }
}
