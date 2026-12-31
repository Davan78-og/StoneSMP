plugins { java }

group = "me.kinetix"
version = "2.3.1"

repositories {
    mavenCentral()
    maven("https://libraries.minecraft.net/") // Mojang libraries, including Brigadier
    maven("https://repo.papermc.io/repository/maven-releases/")
}

val paperVersion = providers.gradleProperty("paperVersion").orElse("26.2.build.122-stable")
dependencies {
    compileOnly("io.papermc.paper:paper-api:${paperVersion.get()}")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

 tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}
