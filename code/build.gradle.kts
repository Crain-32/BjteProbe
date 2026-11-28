// The neutral program model: what a scan reads (input), the code index and the IR. No bytecode library here.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":core"))
    testImplementation(project(":testkit"))
}
