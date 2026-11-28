// The query language: one syntax tree built by a hand-written text parser and by a Java DSL, a type checker, and an
// evaluator over the relations and functions that other modules register. Knows nothing about Spring or bytecode.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":core"))
    testImplementation(project(":testkit"))
}
