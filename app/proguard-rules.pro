# The SSH library finds its ciphers and keys by class name.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.bouncycastle.**
-dontwarn org.newsclub.**
-dontwarn org.apache.logging.**
-dontwarn org.slf4j.**
-dontwarn org.ietf.jgss.**
-dontwarn com.sun.jna.**
# Readable names in the error log.
-keepnames class com.polemarxos.serverdashboard.**
