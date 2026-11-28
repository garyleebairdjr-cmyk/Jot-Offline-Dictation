# Vosk talks to native code through JNA, which relies on reflection.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# sherpa-onnx (punctuation) reads its config objects from native code by field name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
