# ProGuard / R8 rules for Melody Notation Android

# Keep Kotlin Serialization generated serializers and annotated models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.melodynotation.android.bridge.**$$serializer { *; }
-keepclassmembers class com.melodynotation.android.bridge.** {
    *** Companion;
}
-keepclasseswithmembers class com.melodynotation.android.bridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Chaquopy runtime classes
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**
