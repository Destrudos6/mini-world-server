plugins {
    java
}

group = "site.zefx.test"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    // 和 custom/jianghu 用同一个 paper-api 版本；换 MC 版本时两处一起改
    compileOnly("io.papermc.paper:paper-api:26.3.build.277-stable")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.jar {
    archiveFileName.set("uitest.jar")
}
