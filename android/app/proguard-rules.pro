# El puente con la página web: sus métodos se llaman desde JavaScript por nombre.
-keepclassmembers class com.yooko.mitablero.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# Widgets: cada uno debe conservar su propia clase. Si R8 junta clases que se parecen
# (p. ej. "Tus áreas" y "Todas tus tareas"), Glance confunde los widgets y uno se vuelve el otro.
-keep class com.yooko.mitablero.MonthWidget { *; }
-keep class com.yooko.mitablero.WeekWidget { *; }
-keep class com.yooko.mitablero.AreasWidget { *; }
-keep class com.yooko.mitablero.TasksWidget { *; }
-keep class com.yooko.mitablero.*WidgetReceiver { *; }
-keep class com.yooko.mitablero.FilterActivity
