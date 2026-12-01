// The launcher's logic that needs no Android: the settings schema, the texts and their
// translations, the corner buttons, the sun's phases, the releases, the carried settings.
// Plain Kotlin on the JVM, so its tests run in seconds without an emulated TV.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "17"
}

dependencies {
    // Android has org.json built in, so the launcher does not carry a copy of its own
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
