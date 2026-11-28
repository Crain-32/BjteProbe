// Version arithmetic, diagnostics and evidence, and the SPIs every other module builds on. No dependencies.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    testImplementation(project(":testkit"))
}
