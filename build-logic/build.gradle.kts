plugins {
    `kotlin-dsl`
}

gradlePlugin {
    plugins {
        create("fixture") {
            id = "bjteprobe.fixture"
            implementationClass = "bjteprobe.FixturePlugin"
        }
        create("fixtureConsumer") {
            id = "bjteprobe.fixture-consumer"
            implementationClass = "bjteprobe.FixtureConsumerPlugin"
        }
    }
}
