plugins { java }
version = "2.2.0"
val paperVersion = providers.gradleProperty("paperVersion").orElse("26.2-R0.1-SNAPSHOT")
dependencies { compileOnly("io.papermc.paper:paper-api:${paperVersion.get()}") }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
