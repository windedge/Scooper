############ default rules start ###############

-keep class kotlin.** { *; }
-keep class org.jetbrains.skia.** { *; }
-keep class org.jetbrains.skiko.** { *; }

-assumenosideeffects public class androidx.compose.runtime.ComposerKt {
    void sourceInformation(androidx.compose.runtime.Composer,java.lang.String);
    void sourceInformationMarkerStart(androidx.compose.runtime.Composer,int,java.lang.String);
    void sourceInformationMarkerEnd(androidx.compose.runtime.Composer);
    boolean isTraceInProgress();
    void traceEventStart(int, java.lang.String);
    void traceEventEnd();
}

# Kotlinx Coroutines Rules
# https://github.com/Kotlin/kotlinx.coroutines/blob/master/kotlinx-coroutines-core/jvm/resources/META-INF/proguard/coroutines.pro

-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}
-dontwarn java.lang.instrument.ClassFileTransformer
-dontwarn sun.misc.SignalHandler
-dontwarn java.lang.instrument.Instrumentation
-dontwarn sun.misc.Signal
-dontwarn java.lang.ClassValue
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement

# https://github.com/Kotlin/kotlinx.coroutines/issues/2046
-dontwarn android.annotation.SuppressLint

# https://github.com/JetBrains/compose-jb/issues/2393
-dontnote kotlin.coroutines.jvm.internal.**
-dontnote kotlin.internal.**
-dontnote kotlin.jvm.internal.**
-dontnote kotlin.reflect.**
-dontnote kotlinx.coroutines.debug.internal.**
-dontnote kotlinx.coroutines.internal.**
-keep class kotlin.coroutines.Continuation
-keep class kotlinx.coroutines.CancellableContinuation
-keep class kotlinx.coroutines.channels.Channel
-keep class kotlinx.coroutines.CoroutineDispatcher
-keep class kotlinx.coroutines.CoroutineScope
# this is a weird one, but breaks build on some combinations of OS and JDK (reproduced on Windows 10 + Corretto 16)
-dontwarn org.graalvm.compiler.core.aarch64.AArch64NodeMatchRules_MatchStatementSet*

########### default rules end ##################

-keep class java.net.http.** { *; }
-dontwarn java.net.http.**

-keep class org.apache.** { *; }
-keep class org.jetbrains.** { *; }
-keep class org.slf4j.** { *; }  # slf4j providers are only referenced via META-INF/services
-keep class org.sqlite.** { *; }
-keep class org.orbitmvi.** { *; }
-keep class scooper.** { *; }

# scoop-ai engine excludes ktor and koog serialization-jackson (openai-compatible
# transport only); koog feature.remote and logback optional deps are never loaded.
-dontwarn io.ktor.**
-dontwarn ai.koog.serialization.jackson.**
-dontwarn jakarta.servlet.**
-dontwarn jakarta.mail.**
-dontwarn org.codehaus.janino.**
-dontwarn org.codehaus.commons.compiler.**
-dontwarn org.tukaani.xz.**
-dontwarn kotlinx.coroutines.slf4j.**
-dontwarn com.formdev.flatlaf.**

# GraalVM SDK annotations referenced by kotlin-logging's JVM target class, absent on HotSpot
-dontwarn com.oracle.svm.core.annotate.**

# Disable ProGuard optimization to avoid ClassFormatError:
# Kotlin compiler generates duplicated LocalVariableTable entries for inline functions ($i$f$getDp),
# and ProGuard's optimization step can produce invalid class files.
# See: https://youtrack.jetbrains.com/issue/KT-76432
-dontoptimize

# Koog builds tool descriptors with kotlin-reflect, which resolves supertypes recorded
# in @Metadata. The implements rule keeps tool set implementations but not the interfaces
# they implement, so keep the API interfaces explicitly.
-keep class ai.koog.agents.core.tools.reflect.ToolSet { *; }
-keep class * implements ai.koog.agents.core.tools.reflect.ToolSet { *; }
-keep interface com.scoopai.core.tools.api.** { *; }
