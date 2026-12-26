plugins {
    `java-library`
}

group = "souhi.transport"
version = "1.0.1-beta.1"

repositories {
    mavenCentral()
    maven("https://repo.lanink.cn/repository/maven-public/")
}

val nukkitMot = "com.nukkit-mot:nukkit-mot:1.26.60-R1"
val lombok = "org.projectlombok:lombok:1.18.34"

dependencies {
    compileOnly(nukkitMot)
    compileOnly(lombok)
    annotationProcessor(lombok)

    // MOT's transitive Netty/runtime dependencies are needed by packet decoding tests; the plugin jar bundles nothing.
    testImplementation(nukkitMot)
    testCompileOnly(lombok)
    testAnnotationProcessor(lombok)
    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

tasks {
    compileJava {
        options.encoding = "UTF-8"
        options.release.set(17)
    }

    compileTestJava {
        options.release.set(17)
    }

    test {
        useJUnitPlatform()
    }
}
