dependencies {
    testImplementation(project(":foundry-api"))
    testImplementation("io.papermc.paper:paper-api:1.21-R0.1-SNAPSHOT")
    compileOnly(project(":foundry-api"))
    compileOnly("io.papermc.paper:paper-api:1.21-R0.1-SNAPSHOT")
}

tasks.processResources {
    val release = project.version.toString()
    inputs.property("version", release)
    filesMatching("plugin.yml") { expand("version" to release) }
}
