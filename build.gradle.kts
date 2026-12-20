buildscript {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
    dependencies {
        // master-SNAPSHOT yerine -SNAPSHOT kullanıyoruz
        classpath("com.github.recloudstream:gradle:-SNAPSHOT")
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.24")
    }
}

tasks.register("clean", Delete::class) {
    delete(rootProject.buildDir)
}
