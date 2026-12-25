package com.alshallah.english2027;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.ArrayList;
import java.util.Map;

/**
 * غلاف التطبيق: يعرض واجهة الويب المحلية من داخل أصول التطبيق (assets) دون إنترنيت،
 * مع جسر نطق أصلي (TextToSpeech) يُتاح للويب عبر window.AndroidTTS.
 */
public class MainActivity extends Activity {

    private static final String HOST = "app.local";
    private static final String START_URL = "https://app.local/index.html";

    private WebView web;
    private TextToSpeech tts;
    private SpeechRecognizer speech;
    private String pendingSpeechLang = "ar-IQ";
    private static final int REQ_RECORD_AUDIO = 77;
    private volatile boolean ttsReady = false;

    /** جسر النطق الأصلي المتاح للويب باسم window.AndroidTTS. */
    private class AndroidTTSBridge {

        @JavascriptInterface
        public boolean available() {
            return ttsReady && tts != null;
        }

        @JavascriptInterface
        public boolean speak(String text, double rate) {
            return speakQueue(text, rate);
        }

        /** ينطق الجمل متتابعة (سطر لكل جملة) بصوت رجل وبسرعة أبطأ وطبقة أخفض. */
        @JavascriptInterface
        public boolean speakQueue(String text, double rate) {
            if (!ttsReady || tts == null || text == null || text.trim().length() == 0) {
                return false;
            }
            try {
                float r = (rate > 0.1f && rate < 4.0f) ? (float) rate : 0.82f;
                tts.setSpeechRate(r);
                tts.setPitch(0.85f);
                pickMaleVoice();
                String[] parts = text.split("\n+");
                boolean first = true;
                int i = 0;
                for (String part : parts) {
                    String t = part.trim();
                    if (t.length() == 0) continue;
                    tts.speak(t, first ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                            null, "e2027-" + (i++));
                    first = false;
                }
                return !first;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void stop() {
            if (tts != null) {
                try {
                    tts.stop();
                } catch (Exception ignored) {
                }
            }
        }
    }


    /** يختار صوتاً رجالياً إنجليزياً إن توفر في محرك النطق، وإلا يبقي الافتراضي. */
    private void pickMaleVoice() {
        try {
            tts.setLanguage(Locale.US);
            java.util.Set<Voice> voices = tts.getVoices();
            if (voices == null) return;
            Voice best = null;
            int bestScore = 0;
            for (Voice v : voices) {
                if (v == null || v.getLocale() == null) continue;
                if (!"en".equals(v.getLocale().getLanguage())) continue;
                String n = v.getName() == null ? "" : v.getName().toLowerCase(Locale.US);
                int score = 1;
                if (n.contains("female") || n.contains("zira") || n.contains("samantha")
                        || n.contains("-x-sfg") || n.contains("-x-iol")
                        || n.contains("-x-gba") || n.contains("-x-gbb")) score -= 100;
                if (n.contains("male") || n.contains("david") || n.contains("daniel")
                        || n.contains("george") || n.contains("guy") || n.contains("brian")
                        || n.contains("arthur") || n.contains("fred") || n.contains("alex")
                        || n.contains("-x-iom") || n.contains("-x-tpd")
                        || n.contains("-x-rjs") || n.contains("-x-fis")) score += 60;
                if (v.getFeatures() != null) {
                    for (String f : v.getFeatures()) {
                        if (f != null && f.toLowerCase(Locale.US).contains("male")
                                && !f.toLowerCase(Locale.US).contains("female")) score += 40;
                    }
                }
                if ("US".equals(v.getLocale().getCountry())) score += 10;
                if (!v.isNetworkConnectionRequired()) score += 5;
                if (score > bestScore) { bestScore = score; best = v; }
            }
            if (best != null && bestScore > 1) tts.setVoice(best);
        } catch (Exception ignored) {
        }
    }

    /** جسر البحث الصوتي الأصلي المتاح للويب باسم window.AndroidSpeech. */
    private class AndroidSpeechBridge {
        @JavascriptInterface
        public boolean available() {
            return SpeechRecognizer.isRecognitionAvailable(MainActivity.this);
        }
        @JavascriptInterface
        public boolean start(String lang) {
            pendingSpeechLang = (lang != null && lang.startsWith("en")) ? "en-US" : "ar-IQ";
            runOnUiThread(new Runnable() {
                @Override public void run() { startSpeech(); }
            });
            return true;
        }
    }

    private void speechError(final String msg) {
        if (web == null) return;
        final String js = "window.__voiceError && window.__voiceError("
                + org.json.JSONObject.quote(msg) + ")";
        web.post(new Runnable() {
            @Override public void run() { web.evaluateJavascript(js, null); }
        });
    }

    private void startSpeech() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speechError("البحث الصوتي غير متاح في هذا الجهاز. اكتب كلمة البحث.");
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        try {
            if (speech != null) { speech.destroy(); speech = null; }
            speech = SpeechRecognizer.createSpeechRecognizer(this);
            speech.setRecognitionListener(new RecognitionListener() {
                @Override public void onResults(Bundle results) {
                    ArrayList<String> list = results.getStringArrayList(
                            SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        final String js = "window.__voiceResult && window.__voiceResult("
                                + org.json.JSONObject.quote(list.get(0)) + ")";
                        if (web != null) web.post(new Runnable() {
                            @Override public void run() { web.evaluateJavascript(js, null); }
                        });
                    } else {
                        speechError("لم أسمع شيئاً واضحاً. حاول مرة أخرى أو اكتب كلمة البحث.");
                    }
                }
                @Override public void onError(int error) {
                    String msg = "تعذر سماع الصوت. حاول مرة أخرى أو اكتب كلمة البحث.";
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                        msg = "لم يُسمح باستخدام الميكروفون. اسمح به من إعدادات التطبيق أو اكتب كلمة البحث.";
                    else if (error == SpeechRecognizer.ERROR_NETWORK
                            || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                        msg = "البحث الصوتي يحتاج إنترنت في هذا الجهاز. اتصل ثم حاول، أو اكتب كلمة البحث.";
                    else if (error == SpeechRecognizer.ERROR_NO_MATCH
                            || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        msg = "لم أسمع شيئاً واضحاً. حاول مرة أخرى أو اكتب كلمة البحث.";
                    speechError(msg);
                }
                @Override public void onReadyForSpeech(Bundle p) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float v) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onPartialResults(Bundle p) {}
                @Override public void onEvent(int t, Bundle p) {}
            });
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, pendingSpeechLang);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, pendingSpeechLang);
            intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            speech.startListening(intent);
        } catch (Exception e) {
            speechError("البحث الصوتي غير متاح حالياً. اكتب كلمة البحث.");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startSpeech();
            } else {
                speechError("لم يُسمح باستخدام الميكروفون. اسمح به من إعدادات التطبيق أو اكتب كلمة البحث.");
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        web.setBackgroundColor(0xFFF1F5F9);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return serve(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // التطبيق يعمل دون إنترنيت: نمنع أي تنقل خارجي.
                return true;
            }
        });

        web.addJavascriptInterface(new AndroidTTSBridge(), "AndroidTTS");
        web.addJavascriptInterface(new AndroidSpeechBridge(), "AndroidSpeech");

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = (status == TextToSpeech.SUCCESS);
                if (ttsReady && web != null) {
                    try {
                        tts.setLanguage(Locale.US);
                    } catch (Exception ignored) {
                    }
                }
            }
        });

        setContentView(web);

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            web.loadUrl(START_URL);
        }
    }

    /** يخدم ملفات الأصول من مسار محلي على النطاق app.local. */
    private WebResourceResponse serve(Uri uri) {
        if (uri == null || !HOST.equals(uri.getHost())) {
            return null;
        }
        String path = uri.getPath();
        if (path == null || path.length() == 0 || "/".equals(path)) {
            path = "/index.html";
        }
        if (path.startsWith("/assets/")) {
            path = path.substring("/assets".length());
        }
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.length() == 0) {
            path = "index.html";
        }
        try {
            AssetManager am = getAssets();
            InputStream in = am.open(path);
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("Cache-Control", "no-store");
            return new WebResourceResponse(mimeOf(path), "utf-8", 200, "OK", headers, in);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, null);
        }
    }

    private static String mimeOf(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html") || p.endsWith(".htm")) return "text/html";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".js")) return "application/javascript";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".otf")) return "font/otf";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    @Override
    public void onBackPressed() {
        if (web == null) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript(
                "(function(){try{return (window.appBack && window.appBack())?1:0;}catch(e){return 0;}})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (!"1".equals(value)) {
                            finish();
                        }
                    }
                });
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        if (tts != null) {
            try {
                tts.stop();
            } catch (Exception ignored) {
            }
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (speech != null) {
            try { speech.destroy(); } catch (Exception ignored) {}
            speech = null;
        }
        if (tts != null) {
            try {
                tts.stop();
                tts.shutdown();
            } catch (Exception ignored) {
            }
            tts = null;
            ttsReady = false;
        }
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
