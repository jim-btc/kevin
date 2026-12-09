# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class dev.kevin.android.**$$serializer { *; }
-keepclassmembers class dev.kevin.android.** { *** Companion; }
-keepclasseswithmembers class dev.kevin.android.** { kotlinx.serialization.KSerializer serializer(...); }
