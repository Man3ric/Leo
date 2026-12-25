# Leo — R8 rules
#
# The release build is fully minified. These keeps are the ones R8 cannot
# infer: reflection-driven code and framework callbacks.

# Media3 resolves renderers, extractors and DRM modules by reflection.
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# The Widevine CDM is loaded by name at runtime.
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.android.gms.**

# WebView features are looked up by name through androidx.webkit.
-keep class androidx.webkit.** { *; }

# Our own model classes are reflected over in tests and diagnostics.
-keep class com.man3ric.leo.core.CapabilityReport { *; }
-keep class com.man3ric.leo.core.VideoCodec { *; }

# Keep annotations used for nullability and keep line numbers for readable crash logs.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, LineNumberTable, SourceFile

# Silence warnings for optional APIs that only exist on newer devices.
-dontwarn android.webkit.**
