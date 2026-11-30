package com.shield.diagnostic;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static com.shield.diagnostic.Probe.*;

public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private TextView status,details,shareText;
    private ProgressBar progress;
    private Button rerun,save,lan;
    private SurfaceView surfaceView;
    private volatile boolean cancelled,running,destroyed;
    private volatile byte[] currentBytes;
    private volatile File currentFile;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ReportTransfer.LanShare share;
    private boolean initialStarted;
    private int oldMode;
    private final int BASE=Color.rgb(17,24,23),GREEN=Color.rgb(103,217,159),FG=Color.rgb(236,245,240);
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BASE);root.setPadding(dp(28),dp(18),dp(28),dp(18));
        TextView title=text("SHIELD  /  TV-DIAGNOSE",26,GREEN);title.setTypeface(null,android.graphics.Typeface.BOLD);
        root.addView(title);
        status=text("Hardware und Google-TV-Funktionen werden geprüft …",17,FG);root.addView(status);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(10);root.addView(progress,new LinearLayout.LayoutParams(-1,dp(10)));
        LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.HORIZONTAL);
        surfaceView=new SurfaceView(this);surfaceView.getHolder().addCallback(this);surfaceView.setKeepScreenOn(true);
        body.addView(surfaceView,new LinearLayout.LayoutParams(0,-1,1));
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setFocusable(true);details=text("Lokale, synthetische Testvideos.\nKeine NVIDIA-Anmeldung erforderlich.\n\nDer Bericht enthält keine Zugangsdaten oder persönlichen Gerätekennungen.",15,FG);details.setPadding(dp(18),dp(6),dp(8),dp(6));
        scroll.addView(details);body.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
        root.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        shareText=text("",14,GREEN);shareText.setTextIsSelectable(true);root.addView(shareText);
        LinearLayout controls=new LinearLayout(this);controls.setOrientation(LinearLayout.HORIZONTAL);
        rerun=button("Erneut testen",()->start());save=button("Bericht speichern",()->exportFile());
        lan=button("Bericht im WLAN",()->toggleShare());
        Button cancel=button("Test abbrechen",()->{cancelled=true;status.setText("Abbruch nach aktuellem Schritt …");});
        for(Button b:new Button[]{rerun,save,lan,cancel})controls.addView(b,new LinearLayout.LayoutParams(0,dp(52),1));
        root.addView(controls);setContentView(root);
        save.setEnabled(false);lan.setEnabled(false);rerun.setEnabled(false);cancel.requestFocus();
    }
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;}
    private Button button(String text,Runnable action){Button b=new Button(this);b.setText(text);b.setAllCaps(false);b.setTextSize(15);b.setFocusable(true);b.setOnClickListener(v->action.run());return b;}
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    @Override public void surfaceCreated(SurfaceHolder holder){
        if(!initialStarted){initialStarted=true;start();}
        else if(!running)rerun.setEnabled(true);
    }
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int height){}
    @Override public void surfaceDestroyed(SurfaceHolder h){ /* may be recreated during refresh-mode switch */ }
    private void ui(Runnable r){if(!destroyed)runOnUiThread(()->{if(!destroyed)r.run();});}
    private void update(String s,int p){ui(()->{status.setText(s);progress.setProgress(p);});}
    private void start(){
        if(running||!surfaceView.getHolder().getSurface().isValid())return;
        closeShare();running=true;cancelled=false;rerun.setEnabled(false);save.setEnabled(false);lan.setEnabled(false);progress.setProgress(0);
        shareText.setText("");details.setText("Test läuft. Bitte die Soundbar einschalten und den Fernseher nicht verlassen.");
        final Surface surface=surfaceView.getHolder().getSurface();
        worker.execute(()->diagnose(surface));
    }
    private interface Section {Object get() throws Exception;}
    private void section(JSONObject report,String key,Section f){try{put(report,key,f.get());}catch(Throwable t){put(report,key,err(t));}}
    private JSONObject testDisplayModes()throws Exception{
        final JSONObject[] result=new JSONObject[1];
        final CountDownLatch set=new CountDownLatch(1);
        ui(()->{try{
            Display d=getWindowManager().getDefaultDisplay();
            Display.Mode best=null;
            for(Display.Mode m:d.getSupportedModes())if(m.getRefreshRate()>=119&&(best==null||m.getPhysicalWidth()>best.getPhysicalWidth()||(m.getPhysicalWidth()==best.getPhysicalWidth()&&m.getRefreshRate()>best.getRefreshRate())))best=m;
            WindowManager.LayoutParams p=getWindow().getAttributes();oldMode=p.preferredDisplayModeId;
            result[0]=obj("before",mode(d.getMode()),"requested_best_120hz_mode",best==null?JSONObject.NULL:mode(best));
            if(best!=null){p.preferredDisplayModeId=best.getModeId();getWindow().setAttributes(p);}
        }catch(Throwable t){result[0]=err(t);}finally{set.countDown();}});
        if(!set.await(4,TimeUnit.SECONDS))return obj("error","UI mode request timeout");
        Thread.sleep(1800);
        CountDownLatch observed=new CountDownLatch(1);
        ui(()->{try{put(result[0],"observed_after_request",mode(getWindowManager().getDefaultDisplay().getMode()));}
            catch(Throwable t){put(result[0],"observe_error",err(t));}finally{observed.countDown();}});
        if(!observed.await(4,TimeUnit.SECONDS))put(result[0],"observe_error","timeout");
        return result[0];
    }
    private void restoreMode(){ui(()->{WindowManager.LayoutParams p=getWindow().getAttributes();p.preferredDisplayModeId=oldMode;getWindow().setAttributes(p);});}
    private void diagnose(Surface surface){
        String time=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.ROOT).format(new Date());
        JSONObject r=obj("schema","shield-diagnostic/v1","app_version","1.0","tested_at",time,
                "target","Philips 55OLED708/12","scope","Local capabilities, not NVIDIA entitlement/server delivery");
        JSONArray tests=new JSONArray();put(r,"video_tests",tests);
        try{
            update("System · Anzeige · Grafik",0);section(r,"system",()->system(this));section(r,"display",()->display(this));section(r,"graphics",Probe::graphics);
            update("Codec-Profile · HDR · Audio · Netzwerk",1);section(r,"codecs",Probe::codecs);section(r,"audio",()->audio(this));section(r,"network",()->network(this));
            section(r,"audio_pcm_open",()->AudioTest.run(this));
            if(!cancelled){update("4K/120-Hz-Anzeigemodus anfragen",2);section(r,"display_mode_request",this::testDisplayModes);}
            for(int i=0;i<VideoTest.SAMPLES.length&&!cancelled;i++){
                String sample=VideoTest.SAMPLES[i];update("Decodiertest "+(i+1)+"/"+VideoTest.SAMPLES.length+" · "+sample,2+i);
                long surfaceDeadline=SystemClock.elapsedRealtime()+5000;
                Surface current=surfaceView.getHolder().getSurface();
                while(!current.isValid()&&!cancelled&&SystemClock.elapsedRealtime()<surfaceDeadline){
                    Thread.sleep(100);current=surfaceView.getHolder().getSurface();
                }
                JSONObject test=VideoTest.run(this,current,sample,cancelled,()->cancelled||destroyed);
                tests.put(test);ui(()->details.setText(summary(r)));
            }
        }catch(Throwable t){put(r,"fatal_error",err(t));}finally{restoreMode();}
        put(r,"cancelled",cancelled);put(r,"completed_video_tests",tests.length());
        try{
            currentBytes=(r.toString(2)+"\n").getBytes(StandardCharsets.UTF_8);
            File directory=new File(getFilesDir(),"reports");if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Cannot create reports directory");
            String name="shield-diagnose-"+new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date())+".json";
            File output=new File(directory,name);
            try(FileOutputStream os=new FileOutputStream(output)){os.write(currentBytes);os.getFD().sync();}
            currentFile=output;
            File external=getExternalFilesDir(null);
            if(external!=null)try(FileOutputStream os=new FileOutputStream(new File(external,"shield-diagnose-latest.json"))){os.write(currentBytes);}catch(IOException ignored){}
            update("Bericht gespeichert · prüfe Upload",10);
            final String upload=cancelled?"Teilergebnis lokal gespeichert; kein automatischer Upload.":ReportTransfer.upload(this,currentBytes);
            ui(()->{status.setText(cancelled?"Teilergebnis gespeichert":"Diagnose abgeschlossen");details.setText(summary(r)+"\n\n"+upload);shareText.setText("Datei: "+currentFile.getName());});
        }catch(Throwable t){ui(()->status.setText("Bericht konnte nicht gespeichert werden: "+t.getClass().getSimpleName()));}
        finally {running=false;ui(()->{save.setEnabled(currentBytes!=null);lan.setEnabled(currentBytes!=null);rerun.setEnabled(surfaceView.getHolder().getSurface().isValid());lan.requestFocus();});}
    }
    private String summary(JSONObject r){
        StringBuilder s=new StringBuilder();
        JSONObject sys=r.optJSONObject("system");if(sys!=null)s.append(sys.optString("manufacturer")).append(" ").append(sys.optString("model")).append(" · Android ").append(sys.optString("android")).append("\n");
        JSONObject display=r.optJSONObject("display");if(display!=null){s.append("HDR: ").append(display.opt("hdr_names")).append("\n");JSONObject mode=display.optJSONObject("current_mode");if(mode!=null)s.append("Aktiver Modus: ").append(mode.optInt("width")).append(" × ").append(mode.optInt("height")).append(" @ ").append(mode.optDouble("hz")).append(" Hz\n");}
        JSONArray tests=r.optJSONArray("video_tests");s.append("\nDecodierung:\n");
        if(tests!=null)for(int i=0;i<tests.length();i++){
            JSONObject t=tests.optJSONObject(i);if(t==null)continue;
            s.append(t.optString("sample")).append(": ").append(t.optString("status"));
            if(t.has("hardware"))s.append(t.optBoolean("hardware")?" [HW]":" [SW]");
            s.append("\n");
        }
        s.append("\nDer Bericht trennt Android-Angaben und gemessene Decodierung. Eine bestätigte Decoderleistung ist kein Nachweis für NVIDIA-Streaming oder physische 120-Hz-Ausgabe.");
        return s.toString();
    }
    private void exportFile(){
        if(currentBytes==null)return;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/json");i.putExtra(Intent.EXTRA_TITLE,currentFile==null?"shield-diagnose.json":currentFile.getName());
        try{startActivityForResult(i,201);}catch(android.content.ActivityNotFoundException e){shareText.setText("Kein Dateiauswahldienst installiert. Bitte Bericht im WLAN verwenden.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==201&&result==RESULT_OK&&data!=null&&data.getData()!=null&&currentBytes!=null){
            try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"w")){
                if(out==null)throw new IOException("No output stream");out.write(currentBytes);shareText.setText("Bericht exportiert.");
            }catch(IOException e){shareText.setText("Export fehlgeschlagen; WLAN-Export weiterhin verfügbar.");}
        }
    }
    private void toggleShare(){
        if(share!=null){closeShare();return;}
        if(currentBytes==null)return;
        try{
            final ReportTransfer.LanShare local=new ReportTransfer.LanShare(currentBytes);share=local;
            shareText.setText("Im selben WLAN am Handy öffnen (einmalig, 5 Minuten):\n"+local.url);
            lan.setText("WLAN-Freigabe beenden");
            local.serve(()->ui(()->{if(share==local){share=null;lan.setText("Bericht im WLAN");shareText.setText("WLAN-Freigabe beendet.");}}));
        }catch(IOException e){shareText.setText("WLAN-Export nicht verfügbar: "+e.getMessage());}
    }
    private void closeShare(){if(share!=null){share.close();share=null;lan.setText("Bericht im WLAN");shareText.setText("");}}
    @Override protected void onStop(){super.onStop();cancelled=true;closeShare();}
    @Override protected void onDestroy(){destroyed=true;cancelled=true;closeShare();worker.shutdownNow();super.onDestroy();}
}
