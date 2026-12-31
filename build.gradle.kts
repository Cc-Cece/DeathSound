plugins {
    java
}

group = "dev.deathsound"
version = "1.3.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    testImplementation("io.papermc.paper:paper-api:26.3.build.+")
}

java {
    // Paper 26.3 requires Java 25.
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    options.compilerArgs.add("-Xlint:deprecation")
}

val runDeathSoundLogicTests = tasks.register<JavaExec>("runDeathSoundLogicTests") {
    description = "Runs unit tests for attenuation, cooldown, rule matching, chance/pool selection, playback mode routing, victim sound key derivation, dance motion/eligibility, test command parsing, config parsing, and resource pack tracking."
    group = "verification"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.deathsound.DeathSoundLogicTest")
    javaLauncher.set(javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) })
    jvmArgs("-ea")
}

tasks.named<Test>("test") {
    enabled = false
}

tasks.check {
    dependsOn(runDeathSoundLogicTests)
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") {
        expand(props)
    }
}
