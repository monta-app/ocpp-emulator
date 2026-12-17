buildscript {
    dependencies {
        constraints {
            classpath(libs.freemarker)
        }
    }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.koin.compiler) apply false
    alias(libs.plugins.kover) apply false
}

allprojects {
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

subprojects {
    plugins.withId("org.jlleitschuh.gradle.ktlint") {
        dependencies {
            constraints {
                add("ktlint", libs.logback.classic)
                add("ktlint", libs.logback.core)
            }
        }
    }
}
