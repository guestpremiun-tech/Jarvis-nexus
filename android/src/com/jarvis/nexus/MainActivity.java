package com.jarvis.nexus;

import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.Context;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.provider.Settings;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraCharacteristics;
import android.media.AudioManager;
import org.json.JSONArray;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;
import android.speech.RecognizerIntent;
import android.speech.RecognitionListener;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.io.FileOutputStream;
import android.net.Uri;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private WebView webView;
    private static final int AUDIO_PERMISSION_REQUEST = 501;
    private static final int VOICE_PERMISSION_REQUEST = 502;
    private static final int MODEL_PICK_REQUEST = 503;
    private static final int TORCH_PERMISSION_REQUEST = 504;
    private boolean torchEnabled = false;
    private String torchCameraId = null;
    // Limite defensivo para no agotar almacenamiento al importar/cargar un GGUF.
    private static final long MAX_MODEL_BYTES = 1024L * 1024L * 1024L;
    private SpeechRecognizer voiceRecognizer;
    private TextToSpeech speechEngine;
    private volatile boolean nativeTtsReady = false;
    private volatile String currentUtteranceId;
    private long utteranceCounter = 0;
    private boolean voiceActive = false;
    private volatile boolean nexusModuleOpen = false;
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
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);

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
        initNativeTts();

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
        if (requestCode == TORCH_PERMISSION_REQUEST) {
            if (grantResults.length > 0 &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED)
                setNexusTorch(true);
            else aiEvent("action", "Permiso de cámara denegado: linterna desactivada.");
            return;
        }
        if (requestCode == AUDIO_PERMISSION_REQUEST && grantResults.length > 0 &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) startWakeService();
    }



    // Voz Android para el WebView: funciona incluso si speechSynthesis no existe.
    private void setNexusTorch(boolean enabled) {
        try {
            if (enabled && Build.VERSION.SDK_INT >= 23 &&
                checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, TORCH_PERMISSION_REQUEST);
                return;
            }
            CameraManager manager = (CameraManager)getSystemService(Context.CAMERA_SERVICE);
            if (manager == null) throw new Exception("Cámara no disponible");
            if (torchCameraId == null) {
                for (String id : manager.getCameraIdList()) {
                    Boolean flash = manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (Boolean.TRUE.equals(flash)) {
                        torchCameraId = id;
                        break;
                    }
                }
            }
            if (torchCameraId == null) throw new Exception("Linterna no disponible");
            manager.setTorchMode(torchCameraId, enabled);
            torchEnabled = enabled;
            aiEvent("action", enabled ? "Linterna encendida." : "Linterna apagada.");
        } catch (Exception error) {
            torchEnabled = false;
            aiEvent("action", "La linterna no está disponible o está ocupada.");
        }
    }

    private void nativeTtsEvent(final String type, final String value) {
        final String js = "window.jarvisNativeTtsEvent && window.jarvisNativeTtsEvent(" +
            JSONObject.quote(type) + "," + JSONObject.quote(value == null ? "" : value) + ")";
        runOnUiThread(new Runnable() {
            @Override public void run() {
                if (webView != null) webView.evaluateJavascript(js, null);
            }
        });
    }

    private void initNativeTts() {
        speechEngine = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(final int status) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (status != TextToSpeech.SUCCESS || speechEngine == null) {
                            nativeTtsReady = false;
                            nativeTtsEvent("error", "No se pudo iniciar el motor de voz Android.");
                            return;
                        }
                        Locale language = null;
                        Locale[] choices = {
                            new Locale("es", "PY"), new Locale("es", "MX"),
                            new Locale("es", "ES"), new Locale("es")
                        };
                        for (Locale candidate : choices) {
                            if (speechEngine.isLanguageAvailable(candidate) >= TextToSpeech.LANG_AVAILABLE) {
                                language = candidate;
                                break;
                            }
                        }
                        if (language == null ||
                            speechEngine.setLanguage(language) < TextToSpeech.LANG_AVAILABLE) {
                            nativeTtsReady = false;
                            nativeTtsEvent("error", "No hay una voz en español instalada. Revisa Texto a voz en Ajustes.");
                            return;
                        }
                        speechEngine.setPitch(0.95f);
                        speechEngine.setSpeechRate(1.0f);
                        speechEngine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override public void onStart(String id) {
                                if (id.equals(currentUtteranceId)) nativeTtsEvent("start", "");
                            }
                            @Override public void onDone(String id) {
                                if (id.equals(currentUtteranceId)) nativeTtsEvent("end", "");
                            }
                            @Override public void onError(String id) {
                                if (id.equals(currentUtteranceId))
                                    nativeTtsEvent("error", "Android no pudo reproducir la voz.");
                            }
                            @Override public void onStop(String id, boolean interrupted) {
                                if (id.equals(currentUtteranceId)) nativeTtsEvent("end", "");
                            }
                        });
                        nativeTtsReady = true;
                    }
                });
            }
        });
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
        if (torchEnabled) setNexusTorch(false);
        nativeTtsReady = false;
        currentUtteranceId = null;
        if (speechEngine != null) {
            speechEngine.stop();
            speechEngine.shutdown();
            speechEngine = null;
        }
        stopNativeVoice();
        inferenceQueue.execute(new Runnable() {
            @Override public void run() {
                if (NATIVE_AI_AVAILABLE && localModelLoaded) {
                    nativeUnloadModel();
                    localModelLoaded = false;
                }
            }
        });
        inferenceQueue.shutdown();
        if (webView != null) { webView.removeJavascriptInterface("JarvisDevice"); webView.destroy(); webView = null; }
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != MODEL_PICK_REQUEST || resultCode != RESULT_OK || data == null) return;
        final Uri uri = data.getData();
        if (uri == null) return;
        aiEvent("importing", "Importando modelo GGUF...");
        inferenceQueue.execute(new Runnable() {
            @Override public void run() {
                File directory = new File(getFilesDir(), "models");
                if (!directory.exists() && !directory.mkdirs()) {
                    aiEvent("error", "No se pudo crear el directorio del modelo."); return;
                }
                File destination = new File(directory, "jarvis-qwen.gguf");
                File temporary = new File(directory, "jarvis-qwen.gguf.tmp");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(temporary)) {
                    if (in == null) throw new java.io.IOException("Archivo inaccesible");
                    byte[] buffer = new byte[65536];
                    int n;
                    long bytes = 0;
                    while ((n = in.read(buffer)) != -1) {
                        bytes += n;
                        if (bytes > MAX_MODEL_BYTES)
                            throw new java.io.IOException("GGUF supera el limite de 1 GiB");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                    verifyGguf(temporary);
                    // En el mismo directorio, renameTo reemplaza atomicamente en Android.
                    // Nunca borrar primero el modelo anterior: si falla, debe conservarse.
                    if (!temporary.renameTo(destination))
                        throw new java.io.IOException("No se pudo guardar el modelo; se conservo el anterior");
                    if (localModelLoaded && NATIVE_AI_AVAILABLE) {
                        nativeUnloadModel();
                        localModelLoaded = false;
                    }
                    aiEvent("imported", "Modelo importado (" + (bytes / 1048576) + " MB).");
                } catch (Exception error) {
                    temporary.delete();
                    aiEvent("error", "Error importando GGUF: " + error.getMessage());
                }
            }
        });
    }

    // El GGUF incluido en assets se instala en almacenamiento privado la primera vez.
    // Se ejecuta en inferenceQueue, nunca en el hilo de interfaz.
    private File ensureNativeModel() throws java.io.IOException {
        File directory = new File(getFilesDir(), "models");
        if (!directory.exists() && !directory.mkdirs())
            throw new java.io.IOException("No se pudo crear models");
        File destination = new File(directory, "jarvis-qwen.gguf");
        if (destination.isFile()) {
            try {
                verifyGguf(destination);
                return destination;
            } catch (java.io.IOException invalid) {
                // Modelo previo corrupto: restaurar desde los assets si existe.
            }
        }
        File temporary = new File(directory, "jarvis-qwen.gguf.tmp");
        try (InputStream in = getAssets().open("jarvis-qwen.gguf");
             FileOutputStream out = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[65536];
            int count;
            long total = 0;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > MAX_MODEL_BYTES)
                    throw new java.io.IOException("Modelo integrado supera 1 GiB");
                out.write(buffer, 0, count);
            }
            out.getFD().sync();
            verifyGguf(temporary);
            if (!temporary.renameTo(destination))
                throw new java.io.IOException("No se pudo guardar el modelo integrado");
        } catch (java.io.IOException error) {
            temporary.delete();
            throw error;
        }
        return destination;
    }

    private static void verifyGguf(File file) throws java.io.IOException {
        if (!file.isFile() || file.length() < 1024L * 1024L ||
            file.length() > MAX_MODEL_BYTES)
            throw new java.io.IOException("Tamano del modelo GGUF fuera del limite permitido");
        try (java.io.FileInputStream input = new java.io.FileInputStream(file)) {
            byte[] magic = new byte[4];
            if (input.read(magic) != 4 || magic[0] != 71 || magic[1] != 71 || magic[2] != 85 || magic[3] != 70)
                throw new java.io.IOException("El archivo seleccionado no es un modelo GGUF válido");
        }
    }

    private boolean hasBundledModel() {
        try (InputStream ignored = getAssets().open("jarvis-qwen.gguf")) {
            return true;
        } catch (java.io.IOException error) {
            return false;
        }
    }

    private void aiEvent(String type, String value) {
        final String js = "window.jarvisNativeAiEvent && window.jarvisNativeAiEvent(" +
            JSONObject.quote(type) + "," + JSONObject.quote(value == null ? "" : value) + ")";
        runOnUiThread(new Runnable() {
            @Override public void run() { if (webView != null) webView.evaluateJavascript(js, null); }
        });
    }

    private class DeviceInfo {

        @JavascriptInterface public void setNexusModuleOpen(boolean open) {
            nexusModuleOpen = open;
        }

        @JavascriptInterface public void toggleFlashlight() {
            runOnUiThread(new Runnable() {
                @Override public void run() { setNexusTorch(!torchEnabled); }
            });
        }

        @JavascriptInterface public int getMediaVolume() {
            AudioManager audio = (AudioManager)getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) return -1;
            int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            return max > 0 ? Math.round(100f * audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max) : -1;
        }

        @JavascriptInterface public void changeMediaVolume(final int delta) {
            if (delta != -1 && delta != 1 && delta != 0) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    AudioManager audio = (AudioManager)getSystemService(Context.AUDIO_SERVICE);
                    if (audio == null) {
                        aiEvent("action", "Audio no disponible.");
                        return;
                    }
                    int stream = AudioManager.STREAM_MUSIC;
                    int current = audio.getStreamVolume(stream);
                    int max = audio.getStreamMaxVolume(stream);
                    int step = Math.max(1, max / 10);
                    int next = delta == 0 ? 0 : Math.max(0, Math.min(max, current + delta*step));
                    audio.setStreamVolume(stream, next, 0);
                    aiEvent("action", "Volumen multimedia: " +
                        (max > 0 ? Math.round(100f * next/max) : 0) + "%.");
                }
            });
        }

        private List<ResolveInfo> listLaunchable() {
            PackageManager pm = getPackageManager();
            Intent query = new Intent(Intent.ACTION_MAIN);
            query.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> result = pm.queryIntentActivities(query, 0);
            Collections.sort(result, new Comparator<ResolveInfo>() {
                @Override public int compare(ResolveInfo first, ResolveInfo second) {
                    String a = String.valueOf(first.loadLabel(pm));
                    String b = String.valueOf(second.loadLabel(pm));
                    return a.compareToIgnoreCase(b);
                }
            });
            return result;
        }

        // Solo apps visibles como lanzables. No requiere QUERY_ALL_PACKAGES.
        @JavascriptInterface public String getLaunchableApps() {
            JSONArray out = new JSONArray();
            Set<String> seen = new HashSet<>();
            try {
                for (ResolveInfo item : listLaunchable()) {
                    if (item.activityInfo == null) continue;
                    String packageName = item.activityInfo.packageName;
                    if (!seen.add(packageName)) continue;
                    JSONObject app = new JSONObject();
                    app.put("name", String.valueOf(item.loadLabel(getPackageManager())));
                    app.put("package", packageName);
                    out.put(app);
                    if (out.length() >= 300) break;
                }
            } catch (Exception error) {
                // Se retorna la lista parcial, sin provocar un cierre de la app.
            }
            return out.toString();
        }

        @JavascriptInterface public void launchListedApp(final String packageName) {
            if (packageName == null || packageName.length() > 200) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        boolean allowed = false;
                        for (ResolveInfo item : listLaunchable()) {
                            if (item.activityInfo != null &&
                                packageName.equals(item.activityInfo.packageName)) {
                                allowed = true;
                                break;
                            }
                        }
                        if (!allowed) {
                            aiEvent("action", "Aplicación no disponible en la lista.");
                            return;
                        }
                        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
                        if (launch == null) {
                            aiEvent("action", "No hay actividad de inicio disponible.");
                            return;
                        }
                        startActivity(launch);
                        aiEvent("action", "Abriendo aplicación...");
                    } catch (Exception error) {
                        aiEvent("action", "No se pudo abrir esa aplicación.");
                    }
                }
            });
        }

        @JavascriptInterface public String getDeviceOverview() {
            JSONObject info = new JSONObject();
            try {
                Intent battery = registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (battery != null) {
                    int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    info.put("battery", level >= 0 && scale > 0 ? Math.round(100f * level / scale) : -1);
                    int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    info.put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING ||
                                         status == BatteryManager.BATTERY_STATUS_FULL);
                }
                info.put("android", Build.VERSION.RELEASE);
                info.put("sdk", Build.VERSION.SDK_INT);
                info.put("device", Build.MANUFACTURER + " " + Build.MODEL);
                info.put("architecture", android.os.Process.is64Bit() ? "64-bit" : "32-bit");
                info.put("memoryFreeMb", Runtime.getRuntime().freeMemory() / (1024 * 1024));
                info.put("memoryMaxMb", Runtime.getRuntime().maxMemory() / (1024 * 1024));
                info.put("uptimeHours", SystemClock.elapsedRealtime() / 3600000L);
                info.put("voiceReady", nativeTtsReady);
                File imported = new File(getFilesDir(), "models/jarvis-qwen.gguf");
                info.put("modelReady", NATIVE_AI_AVAILABLE &&
                    ((imported.isFile() && imported.length() >= 1024L * 1024L) ||
                      hasBundledModel()));
                info.put("nativeAiReady", NATIVE_AI_AVAILABLE);
            } catch (Exception ignored) {}
            return info.toString();
        }

        @JavascriptInterface public void copyText(final String content) {
            if (content == null || content.length() > 10000) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    ClipboardManager clipboard = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText("JARVIS", content));
                        aiEvent("action", "Texto copiado al portapapeles.");
                    }
                }
            });
        }

        @JavascriptInterface public void shareText(final String content) {
            if (content == null || content.trim().isEmpty() || content.length() > 10000) return;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, content);
                    try { startActivity(Intent.createChooser(send, "Compartir desde JARVIS")); }
                    catch (Exception e) { aiEvent("action", "No hay apps para compartir texto."); }
                }
            });
        }

        @JavascriptInterface public boolean speakText(final String words) {
            if (!nativeTtsReady || speechEngine == null || words == null || words.trim().isEmpty())
                return false;
            final String phrase = words.length() > 3000 ? words.substring(0, 3000) : words;
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (!nativeTtsReady || speechEngine == null) {
                        nativeTtsEvent("error", "Motor de voz no disponible.");
                        return;
                    }
                    final String id = "jarvis-tts-" + (++utteranceCounter);
                    currentUtteranceId = id;
                    if (speechEngine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, id) ==
                        TextToSpeech.ERROR) {
                        nativeTtsEvent("error", "No se pudo iniciar la voz de Android.");
                    }
                }
            });
            return true;
        }

        @JavascriptInterface public boolean isNativeTtsReady() {
            return nativeTtsReady;
        }

        @JavascriptInterface public void stopSpeech() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    currentUtteranceId = null;
                    if (speechEngine != null) speechEngine.stop();
                }
            });
        }

        @JavascriptInterface public void importNativeModel() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    picker.setType("*/*");
                    picker.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(picker, MODEL_PICK_REQUEST);
                }
            });
        }

        @JavascriptInterface public void openKnownApp(final String packageName) {
            final String[] allowed = {
                "com.google.android.youtube",
                "com.whatsapp",
                "com.android.chrome",
                "com.spotify.music"
            };
            boolean permitted = false;
            for (String name : allowed) {
                if (name.equals(packageName)) { permitted = true; break; }
            }
            if (!permitted) {
                aiEvent("action", "Aplicación no autorizada.");
                return;
            }
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
                        if (launch == null) {
                            aiEvent("action", "No encuentro esa aplicación instalada.");
                            return;
                        }
                        startActivity(launch);
                        aiEvent("action", "Abriendo aplicación...");
                    } catch (Exception error) {
                        aiEvent("action", "Android no pudo abrir la aplicación.");
                    }
                }
            });
        }

        // Android system actions: user-visible intents, no privileged permissions.
        @JavascriptInterface public void performSystemAction(final String action, final int first, final int second) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        Intent intent;
                        if ("alarm".equals(action)) {
                            if (first < 0 || first > 23 || second < 0 || second > 59) throw new IllegalArgumentException();
                            intent = new Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
                            intent.putExtra(android.provider.AlarmClock.EXTRA_HOUR, first);
                            intent.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, second);
                            intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "JARVIS NEXUS");
                        } else if ("timer".equals(action)) {
                            if (first < 1 || first > 86400) throw new IllegalArgumentException();
                            intent = new Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
                            intent.putExtra(android.provider.AlarmClock.EXTRA_LENGTH, first);
                            intent.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "JARVIS NEXUS");
                        } else if ("alarms".equals(action)) {
                            intent = new Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS);
                        } else if ("calendar".equals(action)) {
                            intent = new Intent(Intent.ACTION_MAIN);
                            intent.addCategory(Intent.CATEGORY_APP_CALENDAR);
                        } else if ("settings".equals(action)) {
                            intent = new Intent(android.provider.Settings.ACTION_SETTINGS);
                        } else if ("music".equals(action)) {
                            intent = new Intent(Intent.ACTION_MAIN);
                            intent.addCategory(Intent.CATEGORY_APP_MUSIC);
                        } else if ("calculator".equals(action)) {
                            intent = new Intent(Intent.ACTION_MAIN);
                            intent.addCategory(Intent.CATEGORY_APP_CALCULATOR);
                        } else if ("camera".equals(action)) {
                            intent = new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                        } else if ("dialer".equals(action)) {
                            intent = new Intent(Intent.ACTION_DIAL);
                        } else if ("files".equals(action)) {
                            intent = new Intent(Intent.ACTION_GET_CONTENT);
                            intent.setType("*/*");
                            intent.addCategory(Intent.CATEGORY_OPENABLE);
                        } else if ("wireless".equals(action)) {
                            intent = new Intent(Settings.ACTION_WIRELESS_SETTINGS);
                        } else if ("tts".equals(action)) {
                            intent = new Intent("com.android.settings.TTS_SETTINGS");
                        } else {
                            aiEvent("action", "Acción no autorizada.");
                            return;
                        }
                        startActivity(intent);
                        aiEvent("action", "Acción enviada a Android. Confirma los datos si el sistema lo solicita.");
                    } catch (android.content.ActivityNotFoundException error) {
                        aiEvent("action", "No encuentro una aplicación compatible para esa acción.");
                    } catch (Exception error) {
                        aiEvent("action", "Android no pudo ejecutar esa acción.");
                    }
                }
            });
        }

        @JavascriptInterface public boolean isNativeAiAvailable() {
            return NATIVE_AI_AVAILABLE;
        }
        @JavascriptInterface public boolean hasNativeModel() {
            File imported = new File(getFilesDir(), "models/jarvis-qwen.gguf");
            return (imported.isFile() && imported.length() >= 1024L * 1024L &&
                    imported.length() <= MAX_MODEL_BYTES) || hasBundledModel();
        }
        @JavascriptInterface public void askNativeAi(final String prompt) {
            if (!NATIVE_AI_AVAILABLE) { aiEvent("error", "Motor llama.cpp no incluido en esta compilación."); return; }
            inferenceQueue.execute(new Runnable() {
                @Override public void run() {
                    try {
                        File model;
                        try {
                            model = ensureNativeModel();
                        } catch (java.io.IOException missing) {
                            aiEvent("error", "No hay modelo GGUF integrado ni importado. Usa IMPORTAR QWEN GGUF.");
                            return;
                        }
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
                    (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)) {
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, AUDIO_PERMISSION_REQUEST);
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
        if (nexusModuleOpen && webView != null) {
            nexusModuleOpen = false;
            webView.evaluateJavascript("window.returnToCore && window.returnToCore()", null);
            return;
        }
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
