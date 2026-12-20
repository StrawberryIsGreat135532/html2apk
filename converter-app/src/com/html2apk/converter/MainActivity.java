if (code < 200 || code >= 300) {
            throw new IOException("Artifact download failed: HTTP " + code);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (InputStream in = conn.getInputStream()) {
            copyStream(in, baos);
        }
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
            if (Build.VERSION.SDK_INT >= 26) {
                return java.time.Instant.parse(iso).toEpochMilli();
            }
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
