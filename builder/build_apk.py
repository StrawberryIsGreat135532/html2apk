import os
import re
import shutil
import struct
import zipfile
import zlib
from pathlib import Path
from xml.sax.saxutils import escape

app_name = os.environ.get("APP_NAME", "My Web App").strip() or "My Web App"
package_id = os.environ.get("PACKAGE_ID", "com.html2apk.myapp").strip()

if not re.match(r"^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$", package_id):
    raise ValueError(f"Invalid Package ID: {package_id}")

build = Path("build")
if build.exists():
    shutil.rmtree(build)

www_dir = build / "assets" / "www"
res_values = build / "res" / "values"
res_mipmap = build / "res" / "mipmap-xxxhdpi"
src_dir = build / "src" / "com" / "html2apk" / "app"

for d in (www_dir, res_values, res_mipmap, src_dir, build / "out" / "obj", build / "out" / "dex", build / "release"):
    d.mkdir(parents=True, exist_ok=True)

# 1. Extract input/bundle.zip
bundle = Path("input/bundle.zip")
icon_dest = res_mipmap / "ic_launcher.png"

if bundle.exists():
    tmp_unzip = build / "unzipped"
    with zipfile.ZipFile(bundle, "r") as zf:
        zf.extractall(tmp_unzip)

    if (tmp_unzip / "icon.png").exists():
        shutil.copyfile(tmp_unzip / "icon.png", icon_dest)

    source_www = tmp_unzip / "www" if (tmp_unzip / "www").exists() else tmp_unzip
    for item in source_www.iterdir():
        if item.name == "icon.png" and source_www == tmp_unzip:
            continue
        dest = www_dir / item.name
        if item.is_dir():
            shutil.copytree(item, dest)
        else:
            shutil.copy2(item, dest)
else:
    raise FileNotFoundError("input/bundle.zip was not found.")

if not (www_dir / "index.html").exists():
    raise FileNotFoundError("index.html was not found inside your selected files.")

# 2. Fallback 192x192 PNG icon if user didn't pick one
if not icon_dest.exists():
    w, h = 192, 192
    row = b"\x00" + (b"\x19\x76\xd2\xff" * w)
    raw = row * h
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xffffffff)
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")
    icon_dest.write_bytes(png)

# 3. Generate AndroidManifest.xml
(build / "AndroidManifest.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{package_id}">
    <uses-permission android:name="android.permission.INTERNET" />
    <application
        android:allowBackup="true"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:usesCleartextTraffic="true">
        <activity
            android:name="com.html2apk.app.MainActivity"
            android:configChanges="orientation|screenSize|keyboardHidden"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
''', encoding="utf-8")

# 4. Generate res/values/strings.xml
(res_values / "strings.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">{escape(app_name)}</string>
</resources>
''', encoding="utf-8")

# 5. Generate MainActivity.java (WebView wrapper)
(src_dir / "MainActivity.java").write_text('''package com.html2apk.app;

import android.app.Activity;
import android.os.Bundle;
import android.view.Window;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        webView = new WebView(this);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);

        webView.setWebViewClient(new WebViewClient());
        webView.loadUrl("file:///android_asset/www/index.html");
        setContentView(webView);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
''', encoding="utf-8")
