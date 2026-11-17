package com.jarvis.nexus;

import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.speech.SpeechRecognizer;
import android.speech.RecognizerIntent;
import android.speech.RecognitionListener;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private WebView webView;
    private static final int AUDIO_PERMISSION_REQUEST = 501;
    private static final int VOICE_PERMISSION_REQUEST = 502;
    private SpeechRecognizer voiceRecognizer;
    private boolean voiceActive = false;
    private final ExecutorService inferenceQueue = Executors.newSingleThreadExecutor();
    private volatile boolean localModelLoaded = false;
    private static final boolean NATIVE_AI_AVAILABLE;
    static {
        boolean loaded = false;
        try { System.loadLibrary("jarvis_llama"); loaded = true; }
        catch (UnsatisfiedLinkError error) { loaded = false; }
        NATIVE_AI_AVAILABLE = loaded;
    }
    private static native boolean nativeLoadModel(String path);
    private static native String nativeGenerate(String prompt, int maxTokens);
    private static native void nativeUnloadModel();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        webView.addJavascriptInterface(new DeviceInfo(), "JarvisDevice");

        webView.setWebViewClient(new WebViewClient() {
            private boolean isTrusted(String url) {
                return "file:///android_asset/index.html".equals(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return !isTrusted(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !isTrusted(request.getUrl().toString());
            }
        });

        setContentView(webView);

        webView.loadUrl("file:///android_asset/index.html");
    }

    private void startWakeService() {
        Intent intent = new Intent(this, WakeService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == VOICE_PERMISSION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startNativeVoice();
            else voiceEvent("error", "Permiso de micrófono denegado");
            return;
        }
        if (requestCode == AUDIO_PERMISSION_REQUEST && grantResults.length > 0 &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) startWakeService();
    }


    private void voiceEvent(String type, String value) {
        if (webView == null) return;
        String payload = JSONObject.quote(value == null ? "" : value);
        webView.evaluateJavascript("window.jarvisNativeVoiceEvent && window.jarvisNativeVoiceEvent(" +
            JSONObject.quote(type) + "," + payload + ")", null);
    }

    private void stopNativeVoice() {
        voiceActive = false;
        if (voiceRecognizer != null) {
            voiceRecognizer.cancel();
            voiceRecognizer.destroy();
            voiceRecognizer = null;
        }
    }

    private void startNativeVoice() {
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, VOICE_PERMISSION_REQUEST);
            return;
        }
        stopNativeVoice();
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceEvent("error", "No hay un servicio de reconocimiento de voz disponible");
            return;
        }
        voiceActive = true;
        voiceRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        voiceRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) { voiceEvent("ready", "Escuchando..."); }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
            @Override public void onError(int error) {
                if (!voiceActive) return;
                voiceEvent("error", "Reconocimiento nativo: código " + error);
                stopNativeVoice();
                voiceEvent("end", "");
            }
            @Override public void onResults(Bundle results) {
                if (!voiceActive) return;
                ArrayList<String> phrases = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                String transcript = phrases != null && !phrases.isEmpty() ? phrases.get(0) : "";
                stopNativeVoice();
                if (!transcript.trim().isEmpty()) voiceEvent("result", transcript);
                voiceEvent("end", "");
            }
        });
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-PY");
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        try {
            voiceRecognizer.startListening(intent);
            voiceEvent("starting", "");
        } catch (Exception error) {
            stopNativeVoice();
            voiceEvent("error", "No se pudo iniciar el reconocimiento nativo");
        }
    }

    @Override protected void onDestroy() {
        stopNativeVoice();
        inferenceQueue.shutdown();
        if (webView != null) webView.destroy();
        super.onDestroy();
    }

    private void aiEvent(String type, String value) {
        final String js = "window.jarvisNativeAiEvent && window.jarvisNativeAiEvent(" +
            JSONObject.quote(type) + "," + JSONObject.quote(value == null ? "" : value) + ")";
        runOnUiThread(new Runnable() {
            @Override public void run() { if (webView != null) webView.evaluateJavascript(js, null); }
        });
    }

    private class DeviceInfo {
        @JavascriptInterface public boolean isNativeAiAvailable() {
            return NATIVE_AI_AVAILABLE;
        }
        @JavascriptInterface public boolean hasNativeModel() {
            return new File(getFilesDir(), "models/jarvis-qwen.gguf").isFile();
        }
        @JavascriptInterface public void askNativeAi(final String prompt) {
            if (!NATIVE_AI_AVAILABLE) { aiEvent("error", "Motor llama.cpp no incluido en esta compilación."); return; }
            inferenceQueue.execute(new Runnable() {
                @Override public void run() {
                    try {
                        File model = new File(getFilesDir(), "models/jarvis-qwen.gguf");
                        if (!model.isFile()) { aiEvent("error", "Modelo GGUF no instalado dentro de la aplicación."); return; }
                        if (!localModelLoaded) {
                            if (!nativeLoadModel(model.getAbsolutePath())) {
                                aiEvent("error", "No se pudo cargar el modelo GGUF."); return;
                            }
                            localModelLoaded = true;
                        }
                        String answer = nativeGenerate(prompt, 192);
                        aiEvent("result", answer == null ? "" : answer);
                    } catch (Throwable error) {
                        aiEvent("error", "Fallo del motor de IA: " + error.getClass().getSimpleName());
                    }
                }
            });
        }

        @JavascriptInterface public void startNativeRecognition() {
            runOnUiThread(new Runnable() { @Override public void run() { startNativeVoice(); } });
        }
        @JavascriptInterface public void stopNativeRecognition() {
            runOnUiThread(new Runnable() { @Override public void run() { stopNativeVoice(); } });
        }

        @JavascriptInterface
        public void startWakeListening() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                if (Build.VERSION.SDK_INT >= 23 &&
                    (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                     checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA}, AUDIO_PERMISSION_REQUEST);
                } else startWakeService();
                }
            });
        }

        @JavascriptInterface
        public void stopWakeListening() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    stopService(new Intent(MainActivity.this, WakeService.class));
                }
            });
        }

        @JavascriptInterface
        public int getBatteryPercent() {
            Intent battery = registerReceiver(
                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            );
            if (battery == null) return -1;
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return -1;
            return Math.round(100f * level / scale);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
