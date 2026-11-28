// The jackson domain: Jackson: the types it reads and writes, as the libraries that use it hand them over (spring's
// message converters), its own annotations' classes, and Boot's Jackson components' nested classes. A library domain of
// its own, in a Gradle module of its own. It knows plain Java through code-query, and the library through its own
// vocabulary; never Spring's module. Its rules run only under ignoreDeadCode, where the domain is in scope or a domain
// that includes it is.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":code-query"))
    testImplementation(project(":testkit"))
}
