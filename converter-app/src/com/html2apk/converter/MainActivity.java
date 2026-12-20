package com.html2apk.converter;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class MainActivity extends Activity {
    private static final int REQ_FILES = 101;
    private static final int REQ_ICON = 102;

    private EditText etUser, etRepo, etToken, etAppName, etPkg, etPasteHtml;
    private CheckBox cbAutoDelete;
    private TextView tvFiles, tvIcon, tvStatus;
    private Button btnBuild, btnInstall;

    private final List<Uri> pickedFiles = new ArrayList<>();
    private Uri pickedIcon = null;
    private File lastBuiltApk = null;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = getSharedPreferences("html2apk_prefs", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        addHeader(root, "GitHub Setup (Saved on phone)");
        etUser = addInput(root, "GitHub Username", prefs.getString("user", ""), false);
        etRepo = addInput(root, "Repository Name", prefs.getString("repo", "html2apk"), false);
        etToken = addInput(root, "GitHub Token (Contents + Actions R/W)", prefs.getString("token", ""), true);

        CheckBox cbShowToken = new CheckBox(this);
        cbShowToken.setText("Show Token");
        cbShowToken.setOnCheckedChangeListener((btn, checked) -> {
            etToken.setInputType(checked
                    ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
            etToken.setSelection(etToken.getText().length());
        });
        root.addView(cbShowToken);

        cbAutoDelete = new CheckBox(this);
        cbAutoDelete.setText("Delete artifact from GitHub after download");
        cbAutoDelete.setChecked(prefs.getBoolean("autodel", true));
        root.addView(cbAutoDelete);

        addHeader(root, "App Details");
        etAppName = addInput(root, "App Name", "My Web App", false);
        etPkg = addInput(root, "Package ID (e.g. com.name.app)", "com.html2apk.myapp", false);

        Button btnPickIcon = makeButton("Pick Icon Image (Optional)", "#475569");
        btnPickIcon.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_ICON);
        });
        root.addView(btnPickIcon);
        tvIcon = addInfo(root, "Icon: Default blue icon");

        addHeader(root, "Web Files (HTML / CSS / JS or .zip)");
        Button btnPickFiles = makeButton("Pick Files or .zip", "#2563EB");
        btnPickFiles.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_FILES);
        });
        root.addView(btnPickFiles);
        tvFiles = addInfo(root, "No files selected (or paste HTML below):");

        etPasteHtml = new EditText(this);
        etPasteHtml.setHint("Optional: Paste index.html directly if no files picked");
        etPasteHtml.setMinLines(4);
        etPasteHtml.setText("<h1>Hello from Android!</h1>\n<button onclick=\"alert('Works!')\">Tap</button>");
        root.addView(etPasteHtml);

        btnBuild = makeButton("Convert to APK", "#16A34A");
        btnBuild.setOnClickListener(v -> startBuild());
        root.addView(btnBuild);

        tvStatus = addInfo(root, "Ready.");
        tvStatus.setTextColor(Color.parseColor("#1E293B"));

        btnInstall = makeButton("Install Built APK", "#7C3AED");
        btnInstall.setVisibility(View.GONE);
        btnInstall.setOnClickListener(v -> installApk());
        root.addView(btnInstall);

        setContentView(scroll);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;

        if (requestCode == REQ_FILES) {
            pickedFiles.clear();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    pickedFiles.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                pickedFiles.add(data.getData());
            }
            tvFiles.setText("Selected " + pickedFiles.size() + " file(s).");
        } else if (requestCode == REQ_ICON && data.getData() != null) {
            pickedIcon = data.getData();
            tvIcon.setText("Icon selected: " + getFileName(pickedIcon));
        }
    }

    private void startBuild() {
        String user = etUser.getText().toString().trim();
        String repo = etRepo.getText().toString().trim();
        String token = etToken.getText().toString().trim();
        String appName = etAppName.getText().toString().trim();
        String pkg = etPkg.getText().toString().trim();
        boolean autoDel = cbAutoDelete.isChecked();

        if (user.isEmpty() || repo.isEmpty() || token.isEmpty()) {
            toast("Please enter GitHub Username, Repo, and Token.");
            return;
        }
        if (appName.isEmpty()) appName = "My Web App";

        getSharedPreferences("html2apk_prefs", MODE_PRIVATE).edit()
                .putString("user", user)
                .putString("repo", repo)
                .putString("token", token)
                .putBoolean("autodel", autoDel)
                .apply();

        final String finalAppName = appName;
        btnBuild.setEnabled(false);
        btnInstall.setVisibility(View.GONE);

        executor.execute(() -> {
            try {
                setStatus("Packing files into bundle.zip...");
                byte[] zipBytes = buildBundleZip();
                String b64 = Base64.encodeToString(zipBytes, Base64.NO_WRAP);

                String apiBase = "https://api.github.com/repos/" + user + "/" + repo;
                JSONObject repoInfo = new JSONObject(httpRequest("GET", apiBase, token, null));
                String branch = repoInfo.optString("default_branch", "main");

                setStatus("Uploading bundle to GitHub...");
                String sha = null;
                try {
                    JSONObject existing = new JSONObject(httpRequest("GET", apiBase + "/contents/input/bundle.zip", token, null));
                    sha = existing.optString("sha", null);
                } catch (Exception ignored) {}

                JSONObject putBody = new JSONObject();
                putBody.put("message", "Build " + finalAppName);
                putBody.put("content", b64);
                if (sha != null && !sha.isEmpty()) putBody.put("sha", sha);
                httpRequest("PUT", apiBase + "/contents/input/bundle.zip", token, putBody.toString());

                setStatus("Triggering cloud APK build...");
                long dispatchMs = System.currentTimeMillis();
                JSONObject inputs = new JSONObject();
                inputs.put("app_name", finalAppName);
                inputs.put("package_id", pkg);
                JSONObject dispatchBody = new JSONObject();
                dispatchBody.put("ref", branch);
                dispatchBody.put("inputs", inputs);
                httpRequest("POST", apiBase + "/actions/workflows/build-apk.yml/dispatches", token, dispatchBody.toString());

                long runId = -1;
                String conclusion = "";
                for (int i = 0; i < 45; i++) {
                    Thread.sleep(4000);
                    JSONObject runsObj = new JSONObject(httpRequest(
                            "GET", apiBase + "/actions/workflows/build-apk.yml/runs?event=workflow_dispatch&per_page=5", token, null));
                    JSONArray runs = runsObj.getJSONArray("workflow_runs");
                    if (runs.length() > 0) {
                        JSONObject latest = runs.getJSONObject(0);
                        long createdMs = parseIsoTime(latest.getString("created_at"));
                        if (createdMs >= dispatchMs - 20000) {
                            runId = latest.getLong("id");
                            String status = latest.getString("status");
                            setStatus("Cloud build: " + status + " (" + ((i + 1) * 4) + "s)...");
                            if ("completed".equals(status)) {
                                conclusion = latest.optString("conclusion", "");
                                break;
                            }
                        }
                    } else {
                        setStatus("Waiting for cloud runner...");
                    }
                }

                if (runId == -1 || !"success".equals(conclusion)) {
                    throw new RuntimeException("Build failed or timed out (status: " + conclusion + ").");
                }

                setStatus("Downloading APK artifact...");
                JSONObject artsObj = new JSONObject(httpRequest(
                        "GET", apiBase + "/actions/runs/" + runId + "/artifacts", token, null));
                JSONArray arts = artsObj.getJSONArray("artifacts");
                if (arts.length() == 0) throw new RuntimeException("No artifact found.");
                long artifactId = arts.getJSONObject(0).getLong("id");

                byte[] artifactZip = downloadArtifactZip(apiBase + "/actions/artifacts/" + artifactId + "/zip", token);

                if (autoDel) {
                    try {
                        httpRequest("DELETE", apiBase + "/actions/artifacts/" + artifactId, token, null);
                    } catch (Exception ignored) {}
                }

                setStatus("Extracting APK to Downloads...");
                String safeName = finalAppName.replaceAll("[^a-zA-Z0-9_-]", "");
                if (safeName.isEmpty()) safeName = "app";
                String outFileName = safeName + ".apk";

                File cacheApk = new File(getCacheDir(), "last_built.apk");
                extractApkFromZip(artifactZip, cacheApk);
                saveApkToDownloads(cacheApk, outFileName);
                lastBuiltApk = cacheApk;

                runOnUiThread(() -> {
                    tvStatus.setText("Done! Saved to Downloads/" + outFileName);
                    btnInstall.setVisibility(View.VISIBLE);
                    btnBuild.setEnabled(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvStatus.setText("Error: " + e.getMessage());
                    btnBuild.setEnabled(true);
                });
            }
        });
    }

    private byte[] buildBundleZip() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            if (pickedFiles.size() == 1 && getFileName(pickedFiles.get(0)).toLowerCase().endsWith(".zip")) {
                try (InputStream in = getContentResolver().openInputStream(pickedFiles.get(0));
                     ZipInputStream zis = new ZipInputStream(in)) {
                    ZipEntry entry;
                    while ((entry = zis.getNextEntry()) != null) {
                        if (entry.isDirectory()) continue;
                        if (pickedIcon != null && entry.getName().equals("icon.png")) continue;
                        zos.putNextEntry(new ZipEntry(entry.getName()));
                        copyStream(zis, zos);
                        zos.closeEntry();
                    }
                }
            } else if (!pickedFiles.isEmpty()) {
                for (Uri uri : pickedFiles) {
                    zos.putNextEntry(new ZipEntry("www/" + getFileName(uri)));
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        copyStream(in, zos);
                    }
                    zos.closeEntry();
                }
            } else {
                zos.putNextEntry(new ZipEntry("www/index.html"));
                zos.write(etPasteHtml.getText().toString().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }

            if (pickedIcon != null) {
                try (InputStream in = getContentResolver().openInputStream(pickedIcon)) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, 192, 192, true);
                        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, pngOut);
                        zos.putNextEntry(new ZipEntry("icon.png"));
                        zos.write(pngOut.toByteArray());
                        zos.closeEntry();
                    }
                }
            }
        }
        return baos.toByteArray();
    }

    private void extractApkFromZip(byte[] zipData, File destFile) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipData))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().toLowerCase().endsWith(".apk")) {
                    try (FileOutputStream fos = new FileOutputStream(destFile)) {
                        copyStream(zis, fos);
                    }
                    return;
                }
            }
        }
        throw new IOException("No .apk found inside downloaded artifact.");
    }

    private void saveApkToDownloads(File srcApk, String fileName) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("Could not create file in Downloads.");
            try (InputStream in = new FileInputStream(srcApk);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                copyStream(in, out);
            }
        } else {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dl.exists()) dl.mkdirs();
            try (InputStream in = new FileInputStream(srcApk);
                 OutputStream out = new FileOutputStream(new File(dl, fileName))) {
                copyStream(in, out);
            }
        }
    }

    private void installApk() {
        if (lastBuiltApk == null || !lastBuiltApk.exists()) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("Please allow 'Install unknown apps' for HTML2APK, then tap Install again.");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        try {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);

            try (InputStream in = new FileInputStream(lastBuiltApk);
                 OutputStream out = session.openWrite("app.apk", 0, lastBuiltApk.length())) {
                copyStream(in, out);
                session.fsync(out);
            }

            Intent intent = new Intent(this, InstallReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(this, sessionId, intent, flags);
            session.commit(pi.getIntentSender());
            session.close();
        } catch (Exception e) {
            toast("Install error: " + e.getMessage());
        }
    }

    private String httpRequest(String method, String urlStr, String token, String jsonBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String resp = stream != null ? readAll(stream) : "";
        if (code < 200 || code >= 300) throw new IOException("HTTP " + code + ": " + resp);
        return resp;
    }

    private byte[] downloadArtifactZip(String urlStr, String token) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/vnd.github+json");

        int code = conn.getResponseCode();
        if (code == 301 || code == 302 || code == 307 || code == 308) {
            String downloadUrl = conn.getHeaderField("Location");
            conn.disconnect();
            conn = (HttpURLConnection) new URL(downloadUrl).openConnection();
            code = conn.getResponseCode();
        }
        if (code < 200 || code >= 300) throw new IOException("Artifact download failed: HTTP " + code);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) { copyStream(in, baos); }
        return baos.toByteArray();
    }

    private String getFileName(Uri uri) {
        String name = "file";
        if ("content".equals(uri.getScheme())) {
            try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) name = c.getString(idx);
                }
            }
        } else if (uri.getPath() != null) {
            name = new File(uri.getPath()).getName();
        }
        return name;
    }

    private long parseIsoTime(String iso) {
        try {
            if (Build.VERSION.SDK_INT >= 26) return java.time.Instant.parse(iso).toEpochMilli();
        } catch (Exception ignored) {}
        return System.currentTimeMillis();
    }

    private void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    private String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        copyStream(in, baos);
        return new String(baos.toByteArray(), StandardCharsets.UTF_8);
    }

    private void setStatus(String msg) { runOnUiThread(() -> tvStatus.setText(msg)); }
    private void toast(String msg) { runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show()); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void addHeader(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(16);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, dp(14), 0, dp(4));
        parent.addView(tv);
    }

    private EditText addInput(LinearLayout parent, String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        parent.addView(et);
        return et;
    }

    private TextView addInfo(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setPadding(0, dp(4), 0, dp(8));
        parent.addView(tv);
        return tv;
    }

    private Button makeButton(String text, String hexColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor(hexColor));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }
}
