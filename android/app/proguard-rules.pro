# JavaScript bridge used by the document view
-keepclassmembers class dev.vantara.servicebook.ui.DocBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
