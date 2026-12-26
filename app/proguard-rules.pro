# Keep JavascriptInterface methods intact
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class uk.co.dnewsholme.rustrecipes.NativeBleBridge { *; }

# WorkManager workers instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class uk.co.dnewsholme.rustrecipes.BackgroundSyncWorker { *; }

# BroadcastReceivers, Services, Widgets, Activities referenced in AndroidManifest.xml
-keep class * extends android.content.BroadcastReceiver { *; }
-keep class * extends android.app.Service { *; }
-keep class * extends android.appwidget.AppWidgetProvider { *; }
-keep class * extends android.app.Activity { *; }
-keep class uk.co.dnewsholme.rustrecipes.CookWidgetProvider { *; }
-keep class uk.co.dnewsholme.rustrecipes.TimerAlarmReceiver { *; }
-keep class uk.co.dnewsholme.rustrecipes.TimerBootReceiver { *; }
-keep class uk.co.dnewsholme.rustrecipes.CookTrackingService { *; }

# Keep BuildConfig fields
-keep class uk.co.dnewsholme.rustrecipes.BuildConfig { *; }

# Preserve Kotlin metadata for reflection and coroutines
-keep class kotlin.Metadata { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepattributes SourceFile, LineNumberTable
