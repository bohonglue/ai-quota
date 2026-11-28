# Glance 的 ActionCallback 透過反射建立
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
# WorkManager 用反射建立 Worker
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
