package com.jarvis.nexus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.media.AudioManager;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraAccessException;
import java.text.SimpleDateFormat;
import java.util.Date;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.os.Bundle;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class WakeService extends Service implements RecognitionListener {
    public static final String STOP = "com.jarvis.nexus.STOP_WAKE";
    private static final String CHANNEL = "jarvis_wake";
    // La palabra de activacion debe estar completa, no dentro de otra palabra.
    private static final Pattern WAKE_WORD =
        Pattern.compile("(?iu)(?<!\\p{L})jarvis(?!\\p{L})");
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean running;
    private boolean speaking;
    private boolean awaitingCommand;
    private String flashlightCameraId;
    private boolean flashlightOn;
    private final Runnable commandTimeout = new Runnable() {
        @Override public void run() { awaitingCommand = false; }
    };
    private final Runnable retry = new Runnable() {
        @Override public void run() { listen(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                CHANNEL, "JARVIS: escucha activa", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .createNotificationChannel(channel);
        }
        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS || tts == null) return;
                for (Locale choice : new Locale[]{
                        new Locale("es", "PY"),
                        new Locale("es", "MX"),
                        new Locale("es", "ES"),
                        new Locale("es")}) {
                    if (tts.isLanguageAvailable(choice) >= TextToSpeech.LANG_AVAILABLE &&
                        tts.setLanguage(choice) >= TextToSpeech.LANG_AVAILABLE)
                        break;
                }
            }
        });
    }

    private Notification notification() {
        Intent stop = new Intent(this, WakeService.class).setAction(STOP);
        PendingIntent pending = PendingIntent.getService(this, 1, stop,
            PendingIntent.FLAG_UPDATE_CURRENT |
            (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS NEXUS")
            .setContentText("Escuchando la palabra Jarvis. Toca Detener para apagar.")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Detener", pending)
            .build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            startForeground(42, notification());
            listen();
        }
        return START_NOT_STICKY;
    }

    private void listen() {
        if (!running || speaking) return;
        handler.removeCallbacks(retry);
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            handler.postDelayed(retry, 10000);
            return;
        }
        try {
            if (recognizer != null) {
                recognizer.destroy();
                recognizer = null;
            }
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(this);
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-PY");
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            recognizer.startListening(i);
        } catch (Exception e) {
            handler.postDelayed(retry, 4000);
        }
    }

    private void rearm() { rearmAfter(3500); }

    private void rearmAfter(long delayMs) {
        if (running && !speaking) {
            handler.removeCallbacks(retry);
            handler.postDelayed(retry, delayMs);
        }
    }

    private String setFlashlight(boolean enabled) {
        if (Build.VERSION.SDK_INT < 23) return "La linterna no está disponible en esta versión de Android.";
        CameraManager cameras = (CameraManager) getSystemService(CAMERA_SERVICE);
        if (cameras == null) return "No pude acceder a la linterna.";
        try {
            if (flashlightCameraId == null) {
                for (String id : cameras.getCameraIdList()) {
                    Boolean hasFlash = cameras.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (Boolean.TRUE.equals(hasFlash)) {
                        flashlightCameraId = id;
                        break;
                    }
                }
            }
            if (flashlightCameraId == null) return "Este dispositivo no tiene una linterna compatible.";
            cameras.setTorchMode(flashlightCameraId, enabled);
            flashlightOn = enabled;
            return enabled ? "Linterna encendida." : "Linterna apagada.";
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            return "No pude cambiar la linterna. Puede estar ocupada por otra aplicación.";
        }
    }

    private String openKnownApp(String normalized) {
        String app = null;
        String packageName = null;
        if (normalized.contains("youtube")) {
            app = "YouTube"; packageName = "com.google.android.youtube";
        } else if (normalized.contains("whatsapp")) {
            app = "WhatsApp"; packageName = "com.whatsapp";
        } else if (normalized.contains("chrome")) {
            app = "Chrome"; packageName = "com.android.chrome";
        } else if (normalized.contains("spotify")) {
            app = "Spotify"; packageName = "com.spotify.music";
        } else if (normalized.contains("ajustes") || normalized.contains("configuracion")) {
            try {
                Intent settings = new Intent(android.provider.Settings.ACTION_SETTINGS);
                settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(settings);
                return "Abriendo ajustes.";
            } catch (Exception e) {
                return "No pude abrir los ajustes.";
            }
        }
        if (packageName == null) return "No reconozco esa aplicación todavía.";
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch == null) return "No encuentro " + app + " instalada.";
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
            return "Abriendo " + app + ".";
        } catch (Exception e) {
            return "Android no permitió abrir " + app + " desde segundo plano.";
        }
    }

    private String handleCommand(String phrase) {
        String normalized = java.text.Normalizer.normalize(
            phrase.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replaceAll("[\\p{M}]", "");
        if (normalized.startsWith("abre ") || normalized.startsWith("abrir ") ||
            normalized.startsWith("abri ") || normalized.startsWith("inicia ") ||
            normalized.startsWith("ejecuta ")) {
            return openKnownApp(normalized);
        }
        if (normalized.contains("linterna") || normalized.contains("flash")) {
            if (normalized.contains("enciende") || normalized.contains("prende") ||
                normalized.contains("activa")) return setFlashlight(true);
            if (normalized.contains("apaga") || normalized.contains("desactiva")) return setFlashlight(false);
            return "Di enciende la linterna o apaga la linterna.";
        }
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (normalized.contains("volumen") || normalized.contains("silencia") ||
            normalized.contains("sin sonido") || normalized.contains("mute")) {
            if (audio == null) return "No pude acceder al volumen.";
            int stream = AudioManager.STREAM_MUSIC;
            int current = audio.getStreamVolume(stream);
            int max = audio.getStreamMaxVolume(stream);
            if (normalized.contains("silencia") || normalized.contains("sin sonido") ||
                normalized.contains("mute")) {
                audio.setStreamVolume(stream, 0, 0);
                return "He silenciado el volumen multimedia.";
            }
            if (normalized.contains("sube") || normalized.contains("aumenta") ||
                normalized.contains("mas volumen")) {
                audio.setStreamVolume(stream, Math.min(max, current + Math.max(1, max / 10)), 0);
                return "He subido el volumen multimedia.";
            }
            if (normalized.contains("baja") || normalized.contains("reduce") ||
                normalized.contains("menos volumen")) {
                audio.setStreamVolume(stream, Math.max(0, current - Math.max(1, max / 10)), 0);
                return "He bajado el volumen multimedia.";
            }
            return "El volumen multimedia está en el nivel " + current + " de " + max + ".";
        }
        if (normalized.contains("bateria") || normalized.contains("cuanta carga")) {
            Intent battery = registerReceiver(
                null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) return "No pude consultar la batería.";
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level < 0 || scale <= 0) return "No pude consultar la batería.";
            return "Tu batería está al " + Math.round(level * 100f / scale) + " por ciento.";
        }
        if (normalized.contains("hora")) {
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
            return "Son las " + time;
        }
        return "Todavía no tengo esa orden disponible.";
    }

    private void sayThenListen(String answer) {
        speaking = true;
        if (tts != null) tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply");
        long pause = Math.max(2200, Math.min(8500, answer.length() * 95L));
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                speaking = false;
                rearm();
            }
        }, pause);
    }

    @Override public void onResults(Bundle results) {
        ArrayList<String> phrases = results.getStringArrayList(
            SpeechRecognizer.RESULTS_RECOGNITION);
        if (awaitingCommand) {
            awaitingCommand = false;
            handler.removeCallbacks(commandTimeout);
            if (phrases != null && !phrases.isEmpty()) {
                sayThenListen(handleCommand(phrases.get(0)));
            } else rearm();
            return;
        }
        boolean detected = false;
        String inlineCommand = "";
        if (phrases != null) for (String phrase : phrases) {
            Matcher wake = WAKE_WORD.matcher(phrase);
            if (wake.find()) {
                detected = true;
                inlineCommand = phrase.substring(wake.end())
                    .replaceFirst("^[\\p{Punct}\\s]+", "").trim();
                break;
            }
        }
        if (detected) {
            if (!inlineCommand.isEmpty()) {
                sayThenListen(handleCommand(inlineCommand));
            } else {
                awaitingCommand = true;
                handler.removeCallbacks(commandTimeout);
                handler.postDelayed(commandTimeout, 12000);
                sayThenListen("Te escucho");
            }
        } else rearm();
    }

    @Override public void onError(int error) {
        // Avoid rapid Google recognizer restarts after silence or transient errors.
        if (error == SpeechRecognizer.ERROR_NO_MATCH ||
            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            rearmAfter(6000);
        } else if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                   error == SpeechRecognizer.ERROR_CLIENT) {
            rearmAfter(8000);
        } else {
            rearmAfter(5000);
        }
    }
    @Override public void onEndOfSpeech() {}
    @Override public void onReadyForSpeech(Bundle params) {}
    @Override public void onBeginningOfSpeech() {}
    @Override public void onRmsChanged(float rmsdB) {}
    @Override public void onBufferReceived(byte[] buffer) {}
    @Override public void onPartialResults(Bundle partialResults) {}
    @Override public void onEvent(int eventType, Bundle params) {}

    @Override public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (recognizer != null) recognizer.destroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
