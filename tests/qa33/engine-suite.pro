# Keep the original JUnit classes as the consumer; the library itself is shrunk, optimized and obfuscated.
-keep class org.aionlink.**.*Test { *; }
-keep class org.aionlink.**.*Test$* { *; }
-keep class carlinkpro.*Test { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn org.junit.**
