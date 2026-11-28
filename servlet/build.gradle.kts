// The servlet domain: The Servlet API: the components a container, or Boot's @ServletComponentScan, makes by
// annotation. A library domain of its own, in a Gradle module of its own. It knows plain Java through code-query, and
// the library through its own vocabulary; never Spring's module. Its rules run only under ignoreDeadCode, where the
// domain is in scope or a domain that includes it is.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":code-query"))
    testImplementation(project(":testkit"))
}
