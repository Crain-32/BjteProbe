// Reads class files with the JDK's ClassFile API (java.lang.classfile): archives, the code index, and the lifter to IR.
plugins {
    id("bjteprobe.java-conventions")
    id("bjteprobe.fixture-consumer")
}

dependencies {
    api(project(":code"))
    testImplementation(project(":testkit"))
}
