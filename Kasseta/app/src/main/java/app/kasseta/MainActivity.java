package app.kasseta;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private WebView web;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.goBack ? goBack() : false", handled -> {
            if (!"true".equals(handled)) moveTaskToBack(true);
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK || result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        new Thread(() -> {
            JSONArray added = new JSONArray();
            int failed = 0;
            for (Uri uri : uris) {
                try {
                    added.put(importTrack(uri));
                } catch (Exception e) {
                    failed++;
                }
            }
            String js = "onImported(" + added + "," + failed + ")";
            runOnUiThread(() -> web.evaluateJavascript(js, null));
        }).start();
    }

    /** Copies the picked file into app storage, so it stays playable if the original is moved. */
    private JSONObject importTrack(Uri uri) throws Exception {
        String name = "track";
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        }
        String type = String.valueOf(getContentResolver().getType(uri));
        String lower = name.toLowerCase(Locale.ROOT);
        String ext;
        if (lower.endsWith(".mp3") || type.equals("audio/mpeg")) ext = ".mp3";
        else if (lower.endsWith(".wav") || type.contains("wav")) ext = ".wav";
        else throw new IllegalArgumentException("format");

        File dir = new File(getFilesDir(), "music");
        dir.mkdirs();
        File out = new File(dir, UUID.randomUUID() + ext);
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        } catch (Exception e) {
            out.delete();
            throw e;
        }

        String title = null, artist = null;
        long duration = 0;
        MediaMetadataRetriever meta = new MediaMetadataRetriever();
        try {
            meta.setDataSource(out.getPath());
            title = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            artist = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String d = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) duration = Long.parseLong(d);
        } catch (Exception ignored) {
            // No tags: the file name is used instead.
        } finally {
            meta.release();
        }
        if (title == null || title.trim().isEmpty()) title = name.replaceAll("(?i)\\.(mp3|wav)$", "");
        return new JSONObject()
                .put("id", out.getName())
                .put("title", title)
                .put("artist", artist == null ? "" : artist)
                .put("dur", duration);
    }

    private AtomicFile library() {
        return new AtomicFile(new File(getFilesDir(), "library.json"));
    }

    private class Bridge {
        @JavascriptInterface
        public void pick() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("audio/*")
                        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, PICK);
            });
        }

        @JavascriptInterface
        public String load() {
            try {
                return new String(library().readFully(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void save(String json) {
            AtomicFile file = library();
            FileOutputStream os = null;
            try {
                os = file.startWrite();
                os.write(json.getBytes(StandardCharsets.UTF_8));
                file.finishWrite(os);
            } catch (Exception e) {
                if (os != null) file.failWrite(os);
            }
        }

        @JavascriptInterface
        public void remove(String id) {
            new File(new File(getFilesDir(), "music"), new File(id).getName()).delete();
        }

        @JavascriptInterface
        public String state() {
            return PlayerService.state;
        }

        /** cmd: play, toggle, next, prev, seek, shuffle, repeat, drop */
        @JavascriptInterface
        public void command(String cmd, String arg) {
            runOnUiThread(() -> {
                if (!cmd.equals("play") && !PlayerService.running) return;
                Intent i = new Intent(MainActivity.this, PlayerService.class)
                        .setAction(cmd).putExtra("arg", arg);
                startService(i);
            });
        }
    }
}
