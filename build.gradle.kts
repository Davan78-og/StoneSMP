plugins { java }

group = "me.kinetix"
version = "2.3.0"

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
}

val paperVersion = providers.gradleProperty("paperVersion").orElse("26.2-R0.1-SNAPSHOT")
dependencies {
    compileOnly("io.papermc.paper:paper-api:${paperVersion.get()}")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

 tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}
