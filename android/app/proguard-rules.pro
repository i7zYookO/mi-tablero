# El puente con la página web: sus métodos se llaman desde JavaScript por nombre.
-keepclassmembers class com.yooko.mitablero.Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
