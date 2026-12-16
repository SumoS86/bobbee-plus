# jaudiotagger uses reflection for frame bodies and touches desktop-only classes it never needs on Android.
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**

# Settings search reads Settings' fields by name to tell which settings differ from the defaults.
-keepclassmembers class app.bobbee.music.data.Settings { <fields>; }

# The YouTube page's extractor runs YouTube's player JavaScript with Rhino, which loads its classes by name.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
# Rhino refers to desktop-Java classes Android doesn't have (JavaBeans, the javax.script engine wrapper and dynalink);
# the extractor never takes those paths.
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
# It writes the token for a YouTube playlist's next page with protobuf-lite, which finds the generated messages' fields
# by name; renamed, importing a playlist failed in release builds only.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

# The home-screen widget is drawn by a WorkManager worker, and the libraries' own rules keep these classes without
# their constructors, which R8 then drops: the worker couldn't start (the widget stayed on its loading layout) and the
# widget's heart did nothing.
-keep class * extends androidx.work.InputMerger { <init>(); }
-keep class * extends androidx.glance.appwidget.action.ActionCallback { <init>(); }
