// Deterministic contact planning.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
}

dependencies {
    api(project(":core-model"))
    testImplementation(libs.junit)
}

tasks.test {
    systemProperty("test.runtimeClasspath", sourceSets.test.get().runtimeClasspath.asPath)
}

tasks.register<JavaExec>("planHarness") {
    group = "verification"
    description = "Prints the first planned batches for all eight ClickModes."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("com.protoncracker.klicker.engine.PlanHarnessKt")
}
