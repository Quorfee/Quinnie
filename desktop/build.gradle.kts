plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

application {
    mainClass.set("com.quorfee.quinnie.desktop.MainKt")
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":forge-github"))

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}
