package com.jarvis.nexus;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pantalla de inicio 100% nativa, sin WebView. El reactor se rasteriza en C.
 * El chat de Qwen previo permanece como pantalla de compatibilidad mientras
 * se migra la inferencia a esta actividad; no se simula una IA inexistente.
 */
public final class NativeHubActivity extends Activity {
    private static final int BG=Color.rgb(5,11,19), PANEL=Color.rgb(14,29,41);
    private static final int WHITE=Color.rgb(215,237,244), CYAN=Color.rgb(109,209,231);
    private static final int VOICE_REQUEST=3001, CAMERA_REQUEST=3002;
    private static final boolean C_RENDERER;
    static {
        boolean loaded;
        try { System.loadLibrary("jarvis_visual"); loaded=true; }
        catch (UnsatisfiedLinkError e) { loaded=false; }
        C_RENDERER=loaded;
    }
    public static native void nativePixels(int[] pixels,int width,int height,float t);

    private final Handler handler=new Handler(Looper.getMainLooper());
    private TextToSpeech tts;
    private boolean voiceReady=false,torch=false;
    private String torchId=null;
    private View home;
    private String currentModule=null;
    private final String[] modules={"HABLAR","APPS","ALARMAS","HERRAMIENTAS",
                                    "SISTEMA","IA LOCAL","AJUSTES","NOTAS"};
    private final String[] descriptions={"Voz y chat","Aplicaciones instaladas","Alarmas y temporizador",
        "Acciones del dispositivo","Información real","Chat Qwen / compatibilidad",
        "Motor de voz y Android","Notas privadas"};
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        tts=new TextToSpeech(this,status->{
            if(status!=TextToSpeech.SUCCESS || tts==null)return;
            for(Locale locale:new Locale[]{new Locale("es","PY"),new Locale("es","MX"),new Locale("es","ES")}){
                if(tts.isLanguageAvailable(locale)>=TextToSpeech.LANG_AVAILABLE &&
                   tts.setLanguage(locale)>=TextToSpeech.LANG_AVAILABLE){voiceReady=true;break;}
            }
        });
        showHome();
    }
    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if(tts!=null){tts.stop();tts.shutdown();}
        super.onDestroy();
    }
    @Override public void onBackPressed() {
        if(currentModule!=null){showHome();return;}
        super.onBackPressed();
    }
    private void showHome() {
        handler.removeCallbacksAndMessages(null);
        currentModule=null;
        home=new CoreView(this);
        setContentView(home);
        home.setContentDescription("Núcleo de JARVIS con ocho funciones alrededor. Toca un acceso para abrirlo.");
    }
    private int dp(float value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private TextView text(String value,int size,int color) {
        TextView v=new TextView(this);v.setText(value);v.setTextColor(color);
        v.setTextSize(size);v.setPadding(dp(12),dp(12),dp(12),dp(12));return v;
    }
    private LinearLayout layout(){
        LinearLayout v=new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);v.setPadding(dp(12),dp(12),dp(12),dp(18));
        v.setBackgroundColor(BG);return v;
    }
    private void button(LinearLayout box,String label,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);b.setText(label);
        b.setTextColor(WHITE);b.setBackgroundTintList(
            android.content.res.ColorStateList.valueOf(PANEL));
        b.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(52));
        p.setMargins(0,0,0,dp(8));box.addView(b,p);b.setOnClickListener(v->action.run());
    }
    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_SHORT).show();}
    private LinearLayout module(String title){
        currentModule=title;
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout box=layout();scroll.addView(box);setContentView(scroll);
        button(box,"‹ REGRESAR AL NÚCLEO",this::showHome);
        box.addView(text("NEXUS  /  "+title,22,CYAN));
        return box;
    }
    private void open(int item){
        switch(item){
            case 0:voiceModule();break;
            case 1:appsModule();break;
            case 2:alarmModule();break;
            case 3:toolsModule();break;
            case 4:systemModule();break;
            case 5:aiModule();break;
            case 6:settingsModule();break;
            case 7:notesModule();break;
        }
    }
    private void startIntent(Intent intent){
        try{startActivity(intent);}catch(Exception e){toast("No hay una aplicación compatible.");}
    }
    private void voiceModule(){
        LinearLayout box=module("HABLAR");
        box.addView(text("Reconocimiento de voz Android y respuesta sintetizada; la voz necesita un servicio de Android.",13,WHITE));
        button(box,"DICTAR COMANDO",()->{
            Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE,"es-PY");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT,"Habla con JARVIS");
            try{startActivityForResult(i,VOICE_REQUEST);}catch(Exception e){toast("Reconocimiento no disponible.");}
        });
        button(box,"PROBAR VOZ SINTETIZADA",()->say("JARVIS NEXUS. Núcleo nativo en funcionamiento."));
        button(box,"ABRIR CHAT QWEN EXISTENTE",()->startActivity(new Intent(this,MainActivity.class)));
        button(box,"CONFIGURAR VOZ ANDROID",()->startIntent(new Intent("com.android.settings.TTS_SETTINGS")));
    }
    private void say(String phrase){
        if(!voiceReady){toast("Instalá una voz española desde los ajustes de Android.");return;}
        tts.speak(phrase,TextToSpeech.QUEUE_FLUSH,null,"nexus-native");
    }
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code!=VOICE_REQUEST || result!=RESULT_OK || data==null)return;
        ArrayList<String> words=data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if(words==null || words.isEmpty())return;
        String spoken=words.get(0), lower=spoken.toLowerCase(Locale.ROOT);
        toast("Escuchado: "+spoken);
        if(lower.contains("alarma"))alarmModule();
        else if(lower.contains("aplicaci")||lower.contains("apps"))appsModule();
        else if(lower.contains("batería")||lower.contains("bateria")){systemModule();say("Mostrando estado del dispositivo.");}
        else if(lower.contains("linterna")){toolsModule();toggleTorch();}
        else if(lower.contains("calculadora"))openAction("calculator");
        else if(lower.contains("cámara")||lower.contains("camara"))openAction("camera");
        else if(lower.contains("ajustes"))settingsModule();
        else {
            new AlertDialog.Builder(this).setTitle("Transcripción")
                .setMessage(spoken).setPositiveButton("Copiar", (d,w)->copy(spoken))
                .setNeutralButton("Chat", (d,w)->startActivity(new Intent(this,MainActivity.class)))
                .setNegativeButton("Cerrar",null).show();
        }
    }
    private List<ResolveInfo> launchers(){
        Intent query=new Intent(Intent.ACTION_MAIN);query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list=getPackageManager().queryIntentActivities(query,0);
        Collections.sort(list,(a,b)->String.valueOf(a.loadLabel(getPackageManager()))
            .compareToIgnoreCase(String.valueOf(b.loadLabel(getPackageManager()))));
        return list;
    }
    private void appsModule(){
        LinearLayout box=module("APLICACIONES");
        box.addView(text("Aplicaciones visibles en el lanzador de Android. Buscador y desplazamiento nativos.",12,WHITE));
        EditText search=new EditText(this);search.setSingleLine(true);search.setTextColor(WHITE);
        search.setHintTextColor(CYAN);search.setHint("Buscar una aplicación");
        box.addView(search,new LinearLayout.LayoutParams(-1,dp(50)));
        LinearLayout items=layout();box.addView(items);
        List<ResolveInfo> all=launchers();
        Runnable render=()->{
            items.removeAllViews();
            String q=search.getText().toString().toLowerCase(Locale.ROOT);
            int shown=0;
            for(ResolveInfo app:all){
                if(app.activityInfo==null)continue;
                String name=String.valueOf(app.loadLabel(getPackageManager()));
                if(!name.toLowerCase(Locale.ROOT).contains(q))continue;
                String pkg=app.activityInfo.packageName;
                button(items,name,()->{
                    Intent launch=getPackageManager().getLaunchIntentForPackage(pkg);
                    if(launch!=null)startIntent(launch);else toast("App no disponible.");
                });
                if(++shown>=300)break;
            }
            if(shown==0)items.addView(text("No se encontraron aplicaciones visibles.",12,WHITE));
        };
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){render.run();}
            public void afterTextChanged(Editable e){}
        });render.run();
    }
    private int number(EditText edit,int minimum,int maximum,int fallback){
        try{int v=Integer.parseInt(edit.getText().toString().trim());
            return v>=minimum&&v<=maximum?v:-1;}catch(Exception e){return -1;}
    }
    private void alarmModule(){
        LinearLayout box=module("ALARMAS");
        EditText hour=new EditText(this);hour.setInputType(2);hour.setHint("Hora: 0 a 23");
        EditText minute=new EditText(this);minute.setInputType(2);minute.setHint("Minuto: 0 a 59");
        hour.setTextColor(WHITE);minute.setTextColor(WHITE);
        hour.setHintTextColor(CYAN);minute.setHintTextColor(CYAN);
        box.addView(hour);box.addView(minute);
        button(box,"CREAR ALARMA",()->{
            int h=number(hour,0,23,7),m=number(minute,0,59,0);
            if(h<0||m<0){toast("Hora o minuto incorrectos.");return;}
            Intent i=new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR,h);i.putExtra(AlarmClock.EXTRA_MINUTES,m);
            i.putExtra(AlarmClock.EXTRA_MESSAGE,"JARVIS NEXUS");
            i.putExtra(AlarmClock.EXTRA_SKIP_UI,false);startIntent(i);
        });
        EditText seconds=new EditText(this);seconds.setTextColor(WHITE);seconds.setHintTextColor(CYAN);
        seconds.setHint("Minutos (1 a 1440)");seconds.setInputType(2);box.addView(seconds);
        button(box,"INICIAR TEMPORIZADOR",()->{
            int m=number(seconds,1,1440,5);if(m<0){toast("Tiempo no válido.");return;}
            Intent i=new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH,m*60);i.putExtra(AlarmClock.EXTRA_MESSAGE,"JARVIS NEXUS");
            i.putExtra(AlarmClock.EXTRA_SKIP_UI,false);startIntent(i);
        });
        button(box,"VER ALARMAS",()->startIntent(new Intent(AlarmClock.ACTION_SHOW_ALARMS)));
    }
    private void openAction(String action){
        Intent i;
        switch(action){
            case "camera":i=new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);break;
            case "calculator":i=new Intent(Intent.ACTION_MAIN);i.addCategory(Intent.CATEGORY_APP_CALCULATOR);break;
            case "files":i=new Intent(Intent.ACTION_GET_CONTENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);break;
            case "dialer":i=new Intent(Intent.ACTION_DIAL);break;
            case "calendar":i=new Intent(Intent.ACTION_VIEW,CalendarContract.CONTENT_URI);break;
            case "music":i=new Intent(Intent.ACTION_MAIN);i.addCategory(Intent.CATEGORY_APP_MUSIC);break;
            case "wifi":i=new Intent(Settings.ACTION_WIFI_SETTINGS);break;
            case "bluetooth":i=new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);break;
            case "display":i=new Intent(Settings.ACTION_DISPLAY_SETTINGS);break;
            case "battery":i=new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS);break;
            case "storage":i=new Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS);break;
            case "apps":i=new Intent(Settings.ACTION_APPLICATION_SETTINGS);break;
            case "accessibility":i=new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);break;
            case "settings":i=new Intent(Settings.ACTION_SETTINGS);break;
            default:return;
        }
        startIntent(i);
    }
    private void toolsModule(){
        LinearLayout box=module("HERRAMIENTAS");
        String[][] actions={
            {"CÁMARA","camera"},{"CALCULADORA","calculator"},{"ARCHIVOS","files"},
            {"TELÉFONO","dialer"},{"CALENDARIO","calendar"},{"MÚSICA","music"},
            {"WI-FI","wifi"},{"BLUETOOTH","bluetooth"},{"PANTALLA","display"},
            {"BATERÍA / AHORRO","battery"},{"ALMACENAMIENTO","storage"},
            {"APLICACIONES / AJUSTES","apps"},{"ACCESIBILIDAD","accessibility"},
            {"AJUSTES GENERALES","settings"}
        };
        button(box,"LINTERNA: ENCENDER / APAGAR",this::toggleTorch);
        button(box,"VOLUMEN +",()->changeVolume(+1));
        button(box,"VOLUMEN −",()->changeVolume(-1));
        button(box,"SILENCIAR MULTIMEDIA",()->changeVolume(0));
        for(String[] a:actions)button(box,a[0],()->openAction(a[1]));
    }
    private void toggleTorch(){
        if(Build.VERSION.SDK_INT>=23 && checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_REQUEST);return;
        }
        try {
            CameraManager manager=(CameraManager)getSystemService(CAMERA_SERVICE);
            if(manager==null)throw new IllegalStateException();
            if(torchId==null) for(String id:manager.getCameraIdList()){
                Boolean flash=manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if(Boolean.TRUE.equals(flash)){torchId=id;break;}
            }
            if(torchId==null){toast("No hay linterna compatible.");return;}
            manager.setTorchMode(torchId,!torch);torch=!torch;
            toast(torch?"Linterna activada":"Linterna desactivada");
        }catch(Exception e){toast("Linterna ocupada o no disponible.");}
    }
    @Override public void onRequestPermissionsResult(int request,String[] perms,int[] result){
        super.onRequestPermissionsResult(request,perms,result);
        if(request==CAMERA_REQUEST && result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED)
            toggleTorch();
    }
    private void changeVolume(int direction){
        AudioManager audio=(AudioManager)getSystemService(AUDIO_SERVICE);if(audio==null)return;
        int max=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int current=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int next=direction==0?0:Math.min(max,Math.max(0,current+direction*Math.max(1,max/10)));
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,next,0);
        toast("Volumen multimedia: "+(max==0?0:next*100/max)+"%");
    }
    private void systemModule(){
        LinearLayout box=module("SISTEMA");
        Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int pct=-1;
        if(b!=null){int level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),
                          scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,-1);
            if(level>=0&&scale>0)pct=level*100/scale;
        }
        Runtime rt=Runtime.getRuntime();
        File storage=getFilesDir();
        String[] info={
            "Modelo: "+Build.MANUFACTURER+" "+Build.MODEL,
            "Android: "+Build.VERSION.RELEASE+" / SDK "+Build.VERSION.SDK_INT,
            "CPU: "+(android.os.Process.is64Bit()?"64 bits":"32 bits"),
            "ABI: "+Build.SUPPORTED_ABIS[0],
            "Batería: "+(pct<0?"No disponible":pct+"%"),
            "Memoria Java libre: "+rt.freeMemory()/1048576L+" MB",
            "Límite de heap Java: "+rt.maxMemory()/1048576L+" MB",
            "Almacenamiento libre: "+storage.getUsableSpace()/1048576L+" MB",
            "Encendido hace: "+SystemClock.elapsedRealtime()/3600000L+" horas",
            "Motor gráfico C: "+(C_RENDERER?"C / JNI activo":"Modo de respaldo Java"),
            "Voz Android: "+(voiceReady?"Lista":"No disponible o iniciándose")
        };
        for(String row:info)box.addView(text(row,14,WHITE));
        button(box,"ACTUALIZAR INFORMACIÓN",this::systemModule);
    }
    private void aiModule(){
        LinearLayout box=module("IA LOCAL");
        box.addView(text("El núcleo gráfico se ejecuta sin HTML. El chat Qwen permanece en la pantalla anterior mientras se migra el motor. Requiere bibliotecas JNI y GGUF válidos.",14,WHITE));
        button(box,"ABRIR CHAT / QWEN (COMPATIBILIDAD)",
            ()->startActivity(new Intent(this,MainActivity.class)));
        button(box,"RECONOCER VOZ",this::voiceModule);
    }
    private void settingsModule(){
        LinearLayout box=module("AJUSTES");
        button(box,"PROBAR SÍNTESIS DE VOZ",()->say("Sistema de voz JARVIS. Operativo."));
        button(box,"AJUSTES DE VOZ",()->startIntent(new Intent("com.android.settings.TTS_SETTINGS")));
        button(box,"AJUSTES DE PANTALLA",()->openAction("display"));
        button(box,"AJUSTES DE ACCESIBILIDAD",()->openAction("accessibility"));
        button(box,"AJUSTES GENERALES",()->openAction("settings"));
    }
    private void copy(String value){
        ClipboardManager clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        if(clipboard!=null)clipboard.setPrimaryClip(ClipData.newPlainText("JARVIS",value));
        toast("Copiado");
    }
    private void share(String value){
        Intent i=new Intent(Intent.ACTION_SEND);i.setType("text/plain");i.putExtra(Intent.EXTRA_TEXT,value);
        startIntent(Intent.createChooser(i,"Compartir nota"));
    }
    private void notesModule(){
        LinearLayout box=module("NOTAS");
        EditText title=new EditText(this);title.setSingleLine(true);title.setHint("Título");
        title.setTextColor(WHITE);title.setHintTextColor(CYAN);box.addView(title);
        EditText content=new EditText(this);content.setMinLines(4);content.setGravity(Gravity.TOP);
        content.setHint("Escribí una nota privada...");content.setTextColor(WHITE);
        content.setHintTextColor(CYAN);box.addView(content);
        button(box,"GUARDAR NOTA",()->{
            String key=title.getText().toString().trim();
            if(key.isEmpty()||key.length()>80){toast("Título de 1 a 80 caracteres.");return;}
            String value=content.getText().toString();
            if(value.isEmpty()||value.length()>4000){toast("Nota de 1 a 4000 caracteres.");return;}
            getPreferences(MODE_PRIVATE).edit().putString("note:"+key,value).apply();
            toast("Nota guardada.");notesModule();
        });
        LinearLayout stored=layout();box.addView(stored);
        List<String> titles=new ArrayList<>();
        for(String key:getPreferences(MODE_PRIVATE).getAll().keySet())
            if(key.startsWith("note:"))titles.add(key.substring(5));
        Collections.sort(titles);
        for(String key:titles){
            button(stored,key,()->{
                String value=getPreferences(MODE_PRIVATE).getString("note:"+key,"");
                new AlertDialog.Builder(this).setTitle(key).setMessage(value)
                    .setPositiveButton("COPIAR",(d,w)->copy(value))
                    .setNeutralButton("COMPARTIR",(d,w)->share(value))
                    .setNegativeButton("BORRAR",(d,w)->new AlertDialog.Builder(this)
                        .setTitle("¿Borrar nota?").setMessage(key)
                        .setPositiveButton("Borrar",(d2,w2)->{
                            getPreferences(MODE_PRIVATE).edit().remove("note:"+key).apply();
                            notesModule();
                        }).setNegativeButton("Cancelar",null).show())
                    .show();
            });
        }
    }
    private final class CoreView extends View {
        final Paint p=new Paint(3);
        final int n=300;
        final int[] buffer=new int[n*n];
        Bitmap bitmap=Bitmap.createBitmap(n,n,Bitmap.Config.ARGB_8888);
        long lastFrame=0;
        CoreView(Context context){super(context);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        void text(Canvas canvas,String label,float x,float y,float size,int color){
            p.setColor(color);p.setStyle(Paint.Style.FILL);p.setTextSize(size);
            p.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
            p.setTextAlign(Paint.Align.CENTER);canvas.drawText(label,x,y,p);
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);canvas.drawColor(BG);
            final float w=getWidth(),h=getHeight(),cx=w*.5f,cy=h*.52f;
            final float s=Math.min(w,h),radius=Math.min(s*.34f,dp(220));
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1));
            p.setColor(Color.rgb(27,73,93));
            canvas.drawCircle(cx,cy,radius*1.26f,p);
            canvas.drawCircle(cx,cy,radius*.87f,p);
            if(C_RENDERER) {
                nativePixels(buffer,n,n,SystemClock.uptimeMillis()/1000f);
                bitmap.setPixels(buffer,0,n,0,0,n,n);
                p.setColor(Color.WHITE);p.setStyle(Paint.Style.FILL);
                float size=radius*2.15f;
                canvas.drawBitmap(bitmap,null,new android.graphics.RectF(
                    cx-size*.5f,cy-size*.5f,cx+size*.5f,cy+size*.5f),p);
            }else{
                p.setStyle(Paint.Style.STROKE);p.setColor(CYAN);
                for(int ring=0;ring<5;ring++){p.setStrokeWidth(dp(ring%2==0?2:1));
                    canvas.drawCircle(cx,cy,radius*(.45f+ring*.13f),p);}
            }
            text(canvas,"J A R V I S",cx,cy+dp(7),dp(23),WHITE);
            text(canvas,"REACTOR NEXUS  /  C",cx,cy+dp(28),dp(9),CYAN);
            text(canvas,"NEXUS  /  SISTEMA NATIVO",cx,dp(34),dp(12),CYAN);
            text(canvas,"ANDROID "+Build.VERSION.RELEASE+"     •     "+(C_RENDERER?"RENDER C":"RENDER JAVA"),
                cx,h-dp(19),dp(10),CYAN);
            for(int i=0;i<modules.length;i++){
                double angle=(i*Math.PI/4)-Math.PI/2;
                float x=cx+(float)Math.cos(angle)*radius*1.23f;
                float y=cy+(float)Math.sin(angle)*radius*1.23f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(PANEL);
                canvas.drawRoundRect(x-dp(42),y-dp(23),x+dp(42),y+dp(23),dp(5),dp(5),p);
                p.setStyle(Paint.Style.STROKE);p.setColor(Color.rgb(63,124,146));
                canvas.drawRoundRect(x-dp(42),y-dp(23),x+dp(42),y+dp(23),dp(5),dp(5),p);
                text(canvas,modules[i],x,y+dp(4),dp(10),WHITE);
            }
            if(C_RENDERER && SystemClock.uptimeMillis()-lastFrame>230) {
                lastFrame=SystemClock.uptimeMillis();postInvalidateDelayed(230);
            }
        }
        @Override public boolean onTouchEvent(MotionEvent event){
            if(event.getAction()==MotionEvent.ACTION_DOWN)return true;
            if(event.getAction()!=MotionEvent.ACTION_UP)return true;
            float w=getWidth(),h=getHeight(),cx=w*.5f,cy=h*.52f;
            float radius=Math.min(Math.min(w,h)*.34f,dp(220));
            float x=event.getX(),y=event.getY();
            for(int i=0;i<modules.length;i++){
                double a=i*Math.PI/4-Math.PI/2;
                float ox=cx+(float)Math.cos(a)*radius*1.23f,
                      oy=cy+(float)Math.sin(a)*radius*1.23f;
                if(Math.abs(x-ox)<=dp(48)&&Math.abs(y-oy)<=dp(29)){
                    performClick();open(i);return true;
                }
            }
            if(Math.hypot(x-cx,y-cy)<radius*.7){performClick();open(0);return true;}
            return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
