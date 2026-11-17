package com.jarvis.nexus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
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

public class WakeService extends Service implements RecognitionListener {
    public static final String STOP = "com.jarvis.nexus.STOP_WAKE";
    private static final String CHANNEL = "jarvis_wake";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean running;
    private boolean speaking;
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
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && tts != null)
                tts.setLanguage(new Locale("es", "PY"));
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

    private void rearm() {
        if (running && !speaking) {
            handler.removeCallbacks(retry);
            handler.postDelayed(retry, 1500);
        }
    }

    @Override public void onResults(Bundle results) {
        ArrayList<String> phrases = results.getStringArrayList(
            SpeechRecognizer.RESULTS_RECOGNITION);
        boolean detected = false;
        if (phrases != null) for (String phrase : phrases) {
            if (phrase.toLowerCase(Locale.ROOT).contains("jarvis")) {
                detected = true;
                break;
            }
        }
        if (detected) {
            speaking = true;
            if (tts != null) {
                tts.speak("Te escucho", TextToSpeech.QUEUE_FLUSH, null, "wake");
            }
            // Pausa para evitar que el reconocedor escuche la respuesta de JARVIS.
            handler.postDelayed(() -> { speaking = false; rearm(); }, 2300);
        } else rearm();
    }

    @Override public void onError(int error) { rearm(); }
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
