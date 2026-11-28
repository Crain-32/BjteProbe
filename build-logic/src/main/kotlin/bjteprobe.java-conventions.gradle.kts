// Conventions shared by every engine module.
plugins {
    `java-library`
}

group = "dev.crain.bjteprobe"
version = "0.1.0-SNAPSHOT"

val libs = the<VersionCatalogsExtension>().named("libs")

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-serial,-processing"))
}

dependencies {
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testImplementation(libs.findLibrary("assertj").get())
    testRuntimeOnly(libs.findLibrary("junit-platform-launcher").get())
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    // ./gradlew test -PupdateGolden rewrites golden files instead of comparing against them.
    systemProperty("bjteprobe.updateGolden", providers.gradleProperty("updateGolden").isPresent.toString())
    systemProperty("bjteprobe.goldenDir", layout.projectDirectory.dir("src/test/resources/golden").asFile.path)
    // A relation, function or attribute that reads partitions it doesn't declare fails the tests (ReadCheck).
    systemProperty("bjteprobe.checkReads", "true")
    maxHeapSize = "2g"
}
