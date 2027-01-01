# Keep the test APK's entry points and runtime annotations, not the staging APK's dependencies.
-keep class org.telegram.ui.CanaryInstrumentation { *; }
-keep class org.telegram.ui.CanaryRegressionTest { *; }
-keep class org.telegram.ui.ChatGestureTest { *; }
-keep class org.telegram.ui.*PortTest { *; }
-keep class org.junit.** { *; }
-keepattributes *Annotation*,InnerClasses,EnclosingMethod,Signature,SourceFile,LineNumberTable
