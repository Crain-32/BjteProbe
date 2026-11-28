// The validation domain: Bean Validation: the validators a constraint names, and the constrained methods a validator
// calls. A library domain of its own, in a Gradle module of its own. It knows plain Java through code-query, and the
// library through its own vocabulary; never Spring's module. Its rules run only under ignoreDeadCode, where the domain
// is in scope or a domain that includes it is.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":code-query"))
    testImplementation(project(":testkit"))
}
