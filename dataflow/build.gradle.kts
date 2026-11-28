// Dataflow over the neutral IR: abstract values with provenance, an intraprocedural fixpoint, method summaries, call
// resolution and builder grammars. Knows nothing about Spring.
plugins {
    id("bjteprobe.java-conventions")
    id("bjteprobe.fixture-consumer")
}

dependencies {
    api(project(":code"))
    testImplementation(project(":code-classfile"))
    testImplementation(project(":testkit"))
}
