// The code built-in: code as queries see it, apart from any library's knowledge. The relations type, method and
// field, what == and === mean against type, method and field references, and the scope setting. Every query has
// them, without a domain. It reads class files only, through the neutral code model.
plugins {
    id("bjteprobe.java-conventions")
}

dependencies {
    api(project(":code"))
    api(project(":query"))
    testImplementation(project(":testkit"))
}
