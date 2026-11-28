// Test support shared by every module: the fixture matrix, golden files, deterministic text output.
plugins {
    id("bjteprobe.java-conventions")
    id("bjteprobe.fixture-consumer")
}

dependencies {
    api(platform(libs.junit.bom))
    api(libs.junit.jupiter)
    api(libs.assertj)
}
