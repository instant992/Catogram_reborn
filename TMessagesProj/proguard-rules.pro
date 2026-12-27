-keepnames @com.google.android.gms.common.annotation.KeepName class *
-keepclassmembernames class * {
    @com.google.android.gms.common.annotation.KeepName *;
}

-keep @interface androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclasseswithmembers class * { @androidx.annotation.Keep *; }

# R8 removes the constructor call of an unused library object but keeps its new-instance.
# ART registers the finalizer at allocation, so such a Path is finalized with mNativePath == 0,
# and on Android 6-7.1 the native Path finalizer dereferences it (SIGSEGV in FinalizerDaemon).
# Calls to kept constructors are never dropped, and kept Path fields keep their constructed values.
-keepclassmembers class * extends android.graphics.Path {
    <init>(...);
}
-keepclassmembers,allowobfuscation class * {
    android.graphics.Path *;
    android.graphics.Path[] *;
}

# org.webrtc and org.jni_zero: TMessagesProj_Modules/webrtc/consumer-rules.pro
# org.telegram.messenger: only the names that native code and reflection resolve at runtime.
# Before changing these rules see TMessagesProj/proguard-checklist.md and run Tools/r8_keep_check.py.
# Static JNI exports Java_org_telegram_messenger_<Class>_<method> (Utilities, Intro, MediaController, MrzRecognizer).
-keepclasseswithmembers,includedescriptorclasses class org.telegram.messenger.* {
    native <methods>;
}
# gifvideo.cpp: FindClass + GetMethodID, called from the native reader.
-keep class org.telegram.messenger.AnimatedFileDrawableStream {
    int read(int, int);
    void cancel();
    boolean isFinishedLoadingFile();
    boolean isCanceled();
    java.lang.String getFinishedFilePath();
}
# NotificationBadge.BADGERS holds class literals, instances are made with Class.newInstance().
-keep class org.telegram.messenger.NotificationBadge$* implements org.telegram.messenger.NotificationBadge$Badger {
    <init>();
}
-keep class org.telegram.messenger.voip.* { *; }
-keep class org.telegram.SQLite.SQLiteException { <methods>; }
-keep class org.telegram.tgnet.ConnectionsManager { <methods>; }
-keep class org.telegram.tgnet.NativeByteBuffer { *; }
-keep class org.telegram.tgnet.RequestTimeDelegate { *; }
-keep class org.telegram.ui.Stories.recorder.FfmpegAudioWaveformLoader { *; }
-keep class androidx.mediarouter.app.MediaRouteButton { *; }
-keepclassmembers class ** {
    @android.webkit.JavascriptInterface <methods>;
}

-keep class org.telegram.utils.code.highlight.PrismaHighlighter {
    private static native <methods>;
}

# https://developers.google.com/ml-kit/known-issues#android_issues
-keep class com.google.mlkit.nl.languageid.internal.LanguageIdentificationJni { *; }

# WidgetSandbox: JNI_OnLoad uses RegisterNatives; backend methods are called by native workers.
-keep class org.telegram.utils.twidget.WidgetSandboxNative { *; }
# The client's share (filters, gesture arbiter) in the client library: static Java_* exports, resolved by name.
-keepclasseswithmembers,includedescriptorclasses class org.telegram.utils.twidget.WidgetClientNative {
    native <methods>;
}
-keep class org.telegram.utils.twidget.WidgetSandboxBackend { *; }
# The isolated engine process's backend (WidgetEngineService): the same JNI callbacks.
-keep class org.telegram.utils.twidget.WidgetEngineBackend { *; }
# The app zygote instantiates it by the name in the manifest (android:zygotePreloadName).
-keep class org.telegram.utils.twidget.WidgetEnginePreload { *; }

# Huawei Services
-keep class com.huawei.hianalytics.**{ *; }
-keep class com.huawei.updatesdk.**{ *; }
-keep class com.huawei.hms.**{ *; }

# Don't warn about checkerframework and Kotlin annotations
-dontwarn org.checkerframework.**
-dontwarn javax.annotation.**

-keep class io.nano.tex.** {*;}

# JLatexMath: macro/atom classes are loaded reflectively by Class.forName
-keep class org.scilab.forge.jlatexmath.** { *; }
-dontwarn org.scilab.forge.jlatexmath.**

# Use -keep to explicitly keep any other classes shrinking would remove
#-dontoptimize
#-dontobfuscate

-keepnames class ** extends org.telegram.ui.ActionBar.BaseFragment

-keepclassmembernames class androidx.core.widget.NestedScrollView {
    private android.widget.OverScroller mScroller;
    private void abortAnimatedScroll();
}

-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

-keepclassmembers enum * {
     public static **[] values();
     public static ** valueOf(java.lang.String);
}

-keepnames class androidx.recyclerview.widget.RecyclerView
-keepclassmembers class androidx.recyclerview.widget.RecyclerView {
    public void suppressLayout(boolean);
    public boolean isLayoutSuppressed();
}

-repackageclasses
-allowaccessmodification
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-dontwarn android.support.annotation.*
-dontwarn androidx.compose.**

# libtmessages registers these methods in JNI_OnLoad, before any Java playback.
-keep,includedescriptorclasses class androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder {
    native <methods>;
    private java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer, int);
}
-keep class androidx.media3.decoder.ffmpeg.FfmpegLibrary {
    native <methods>;
}
-keep class androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer {
    public <init>(...);
}

# Cronet reads the generated protobuf field names from its schema at runtime.
-keepclassmembers class org.chromium.net.httpflags.** {
    <fields>;
}
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**
-keep class com.chaquo.python.** { *; }
-keep class com.exteragram.** { *; }
-keep class de.robv.android.xposed.** { *; }
-keep class org.mvel2.** { *; }
-dontwarn org.mvel2.**
-dontwarn javax.script.**
-dontwarn java.awt.**
-keep class org.telegram.messenger.* { *; }
-keep class org.telegram.tgnet.* { *; }
-keep class org.telegram.ui.Cells.DialogCell { *; }
-keep class org.telegram.ui.Cells.ChatMessageCell { *; }
-keep class org.telegram.ui.LaunchActivity { *; }
-keep class org.telegram.ui.ChatActivity { *; }
-keep class org.telegram.ui.ActionBar.BaseFragment { *; }
-keep class org.telegram.ui.Components.UItem** { *; }
-keep class org.telegram.ui.Components.RecyclerListView { *; }

-keep class org.telegram.ui.ActionBar.AlertDialog** { *; }

-keep class org.telegram.ui.ActionBar.Theme** { *; }

-keep class org.telegram.ui.ProfileActivity** { *; }

-keep class org.telegram.ui.Components.RLottieDrawable** { *; }

-keep class com.android.dx.** { *; }
-keep class org.telegram.ui.Components.Bulletin** { *; }
-keep class org.telegram.ui.Components.MediaActionDrawable { *; }

# Circle Reactions locates these camera callbacks by name through reflection.
-keep class org.telegram.utils.recorder.round.RoundVideoGlProcessor { *; }
-keep class org.telegram.utils.recorder.round.RoundVideoCodecRecorder { *; }
-keep class org.telegram.utils.recorder.round.RoundVideoOverlayRenderer { *; }
