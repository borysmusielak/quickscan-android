# PDFBox loads parts of itself (fonts, encodings, filters, CMaps) by name. A narrower keep set would
# save a little APK size, but a missed class only breaks at runtime on some PDFs, so keep it whole.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn org.bouncycastle.**
-dontwarn com.gemalto.jp2.**
