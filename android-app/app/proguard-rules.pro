# Keep Kotlin metadata and standard JSON/Android rules clean
-dontwarn okhttp3.**
-dontwarn okio.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# R8 hardening for clean encapsulation when distributed as a release APK
-repackageclasses 'o'
-allowaccessmodification
