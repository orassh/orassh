import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "se.orassh"
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// IntelliJ 2025.1 needs JDK 21 to build; the plugin has no code of its own.
tasks.withType<JavaCompile> {
    options.release = 17
}

// The standalone jar from the Maven build (`./mvnw package` in the repository root), copied under a
// fixed name so that the driver definition can point at it.
val driverJar = tasks.register<Copy>("driverJar") {
    val built = fileTree(rootDir.resolve("../target")) {
        include("orassh-*.jar")
    }
    from(built)
    rename { "orassh-driver.jar" }
    into(layout.buildDirectory.dir("driver"))
    doFirst {
        if (built.files.size != 1) {
            throw GradleException(
                "Expected one orassh-*.jar in ../target (run ./mvnw package first), found ${built.files}")
        }
    }
}

// The artifact version must be numeric and equal to the plugin version: IntelliJ drops the whole
// artifact file when it cannot parse it. Filled in here so that the two cannot drift apart.
tasks.processResources {
    inputs.property("pluginVersion", providers.gradleProperty("pluginVersion"))
    filesMatching("config/extra-artifacts.xml") {
        filter<org.apache.tools.ant.filters.ReplaceTokens>(
            "tokens" to mapOf("pluginVersion" to providers.gradleProperty("pluginVersion").get()))
    }
}

dependencies {
    // Goes into the plugin's lib directory, next to the plugin's own jar.
    runtimeOnly(files(driverJar.map { it.destinationDir.resolve("orassh-driver.jar") }).builtBy(driverJar))
    intellijPlatform {
        intellijIdeaUltimate(providers.gradleProperty("platformVersion"))
        bundledPlugin("com.intellij.database")
        pluginVerifier()
    }
    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    // The IntelliJ test runtime loads JUnit 4 classes at startup.
    testRuntimeOnly("junit:junit:4.13.2")
}

intellijPlatform {
    pluginConfiguration {
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ignoredProblemsFile = layout.projectDirectory.file("verifier-ignored-problems.txt")
        ides {
            create(IntelliJPlatformType.IntellijIdeaUltimate, providers.gradleProperty("platformVersion"))
        }
    }
}

tasks.test {
    useJUnitPlatform()
    // The plugin zip is built first; the test opens it.
    dependsOn(tasks.buildPlugin)
    systemProperty("orassh.pluginVersion", providers.gradleProperty("pluginVersion").get())
    systemProperty("orassh.pluginZip", tasks.buildPlugin.flatMap { it.archiveFile }.get().asFile.absolutePath)
}
