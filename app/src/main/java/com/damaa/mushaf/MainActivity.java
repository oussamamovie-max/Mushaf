package com.damaa.mushaf;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;

import java.io.IOException;
import java.util.ArrayList;

public class MainActivity extends Activity {

    private WebView web;
    private SpeechRecognizer recognizer;
    private AudioManager audio;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean listening = false;
    private boolean preferOffline = true;
    private String lang = "ar-SA";
    private static final int REQ_AUDIO = 77;

    // on-device engine (Vosk)
    private static final String MODEL_DIR = "model-ar";
    private Model voskModel;
    private SpeechService voskService;
    private boolean voskLoading = false;
    private boolean usingVosk = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        try { LibVosk.setLogLevel(LogLevel.WARNINGS); } catch (Throwable ignored) { }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyBars(false);

        web = new WebView(this);
        web.setBackgroundColor(Color.TRANSPARENT);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    private void applyBars(boolean dark) {
        int c = dark ? 0xFF12142B : 0xFFF1F2FC;
        getWindow().setStatusBarColor(c);
        getWindow().setNavigationBarColor(c);
        int flags = View.SYSTEM_UI_FLAG_VISIBLE;
        if (!dark) {
            if (Build.VERSION.SDK_INT >= 23) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
        getWindow().getDecorView().setBackgroundColor(c);
    }

    private void js(final String code) {
        if (web == null) return;
        web.post(new Runnable() {
            @Override public void run() { web.evaluateJavascript(code, null); }
        });
    }

    private boolean hasAudioPermission() {
        return Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /* The recogniser plays a beep every time a session starts; mute it while listening. */
    private void muteBeep(boolean on) {
        int[] streams = { AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_MUSIC };
        for (int st : streams) {
            try {
                audio.adjustStreamVolume(st, on ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
            } catch (Exception ignored) { }
        }
    }

    private void beginSession() {
        if (!listening) return;
        if (recognizer != null) {
            try { recognizer.cancel(); recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(listener);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        if (preferOffline) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        js("window.__onSpeechStart && window.__onSpeechStart()");
        try {
            recognizer.startListening(i);
        } catch (Exception e) {
            scheduleRestart(300);
        }
    }

    private void scheduleRestart(long ms) {
        main.postDelayed(new Runnable() {
            @Override public void run() { beginSession(); }
        }, ms);
    }

    private void stopAll() {
        listening = false;
        main.removeCallbacksAndMessages(null);
        stopVoskService();
        if (recognizer != null) {
            try { recognizer.cancel(); recognizer.destroy(); } catch (Exception ignored) { }
            recognizer = null;
        }
        muteBeep(false);
    }

    private void fail(String code) {
        stopAll();
        js("window.__onSpeechError && window.__onSpeechError(" + JSONObject.quote(code) + ")");
    }

    /* ---------- on-device engine ---------- */
    private boolean hasVoskModel() {
        try {
            String[] l = getAssets().list(MODEL_DIR);
            return l != null && l.length > 0;
        } catch (IOException e) { return false; }
    }

    private void stopVoskService() {
        if (voskService != null) {
            try { voskService.stop(); voskService.shutdown(); } catch (Throwable ignored) { }
            voskService = null;
        }
    }

    private void startEngine() {
        if (usingVosk) startVosk();
        else { muteBeep(true); beginSession(); }
    }

    private void startVosk() {
        if (voskModel != null) { beginVosk(); return; }
        if (voskLoading) return;
        voskLoading = true;
        js("window.__onSpeechInfo && window.__onSpeechInfo('كنحضّر المحرك الداخلي… (أول مرة كياخد شوية)')");
        StorageService.unpack(this, MODEL_DIR, "model-ar",
                (Model model) -> {
                    voskLoading = false;
                    voskModel = model;
                    if (listening && usingVosk) beginVosk();
                },
                (IOException e) -> {
                    voskLoading = false;
                    if (listening) fail("model");
                });
    }

    private void beginVosk() {
        if (!listening || voskModel == null) return;
        stopVoskService();
        try {
            Recognizer rec = new Recognizer(voskModel, 16000.0f);
            voskService = new SpeechService(rec, 16000.0f);
            js("window.__onSpeechStart && window.__onSpeechStart()");
            js("window.__onSpeechEngine && window.__onSpeechEngine('داخلي')");
            if (!voskService.startListening(voskListener)) fail("audio-capture");
        } catch (Throwable e) {
            fail("model");
        }
    }

    private void sendVosk(String json, String key, boolean fin) {
        if (!listening) return;
        try {
            String t = new JSONObject(json).optString(key, "").trim();
            if (t.isEmpty()) return;
            js("window.__onSpeech && window.__onSpeech(" + JSONObject.quote(t) + "," + fin + ")");
            if (fin) js("window.__onSpeechStart && window.__onSpeechStart()");
        } catch (Exception ignored) { }
    }

    private final org.vosk.android.RecognitionListener voskListener = new org.vosk.android.RecognitionListener() {
        @Override public void onPartialResult(String hypothesis) { sendVosk(hypothesis, "partial", false); }
        @Override public void onResult(String hypothesis) { sendVosk(hypothesis, "text", true); }
        @Override public void onFinalResult(String hypothesis) { sendVosk(hypothesis, "text", true); }
        @Override public void onError(Exception e) { if (listening) fail("audio-capture"); }
        @Override public void onTimeout() { if (listening) beginVosk(); }
    };

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle params) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float rmsdB) { }
        @Override public void onBufferReceived(byte[] buffer) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int eventType, Bundle params) { }

        private void send(Bundle b, boolean fin) {
            if (b == null) return;
            ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r == null || r.isEmpty()) return;
            js("window.__onSpeech && window.__onSpeech(" + JSONObject.quote(r.get(0)) + "," + fin + ")");
        }

        @Override public void onPartialResults(Bundle partialResults) { send(partialResults, false); }

        @Override public void onResults(Bundle results) {
            send(results, true);
            if (listening) scheduleRestart(30);
        }

        @Override public void onError(int error) {
            if (!listening) return;
            if (error == 9) { fail("not-allowed"); return; }                    // insufficient permissions
            if ((error == 12 || error == 13) && preferOffline) {                // offline Arabic pack missing
                preferOffline = false; scheduleRestart(50); return;
            }
            if (error == 12 || error == 13) { fail("language"); return; }
            if (error == 2 || error == 1 || error == 4) {                       // network / server
                if (preferOffline) { preferOffline = false; scheduleRestart(50); return; }
                fail("network"); return;
            }
            scheduleRestart(error == 8 ? 400 : 60);                              // no match, timeout, busy...
        }
    };

    private class Bridge {
        @JavascriptInterface public void startSpeech(final String l, final String engine) {
            main.post(new Runnable() {
                @Override public void run() {
                    lang = (l == null || l.isEmpty()) ? "ar-SA" : l;
                    usingVosk = "vosk".equals(engine) && hasVoskModel();
                    listening = true;
                    if (!hasAudioPermission()) {
                        requestPermissions(new String[]{ Manifest.permission.RECORD_AUDIO }, REQ_AUDIO);
                        return;
                    }
                    startEngine();
                }
            });
        }
        @JavascriptInterface public void restartSpeech() {
            main.post(new Runnable() {
                @Override public void run() { if (listening) { if (usingVosk) beginVosk(); else beginSession(); } }
            });
        }
        @JavascriptInterface public void stopSpeech() {
            main.post(new Runnable() { @Override public void run() { stopAll(); } });
        }
        @JavascriptInterface public void setDark(final boolean dark) {
            main.post(new Runnable() { @Override public void run() { applyBars(dark); } });
        }
        @JavascriptInterface public boolean available() {
            return SpeechRecognizer.isRecognitionAvailable(MainActivity.this);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_AUDIO) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (listening) startEngine();
        } else {
            fail("not-allowed");
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (listening) {
            stopAll();
            js("window.__onSpeechError && window.__onSpeechError('paused')");
        }
    }

    @Override
    protected void onDestroy() {
        stopAll();
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
