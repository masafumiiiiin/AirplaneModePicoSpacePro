package com.amen.spatial;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

// The host alone owns time and persistence. No network port or shared storage.
public final class JourneyLink extends ContentProvider {
    private static final String MAIN="com.amen.airplanemodespacepro", WINDOW=MAIN+".window";
    private static final Uri HOST=Uri.parse("content://"+MAIN+".journey");
    private static volatile String packet="", incoming="", expected="";
    private static final java.util.concurrent.ConcurrentHashMap<String,byte[]> cityMaps=new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long heartbeat=0, received=0, published=0;
    private static final long MAX_PACKET_AGE_MS=15000;
    private static final IBinder processToken = new Binder();
    private static IBinder windowProcess;
    private static final AtomicBoolean polling=new AtomicBoolean(false);
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static boolean trusted(android.content.Context c,String name,int id) {
        try {
            PackageManager pm=c.getPackageManager();
            return pm.getApplicationInfo(name,0).uid==id && pm.checkSignatures(c.getPackageName(),name)==PackageManager.SIGNATURE_MATCH;
        } catch(Exception ignored) {return false;}
    }
    public boolean onCreate(){return true;}
    public Bundle call(String method,String arg,Bundle extras){
        android.content.Context c=getContext();
        if(c==null || !MAIN.equals(c.getPackageName()) || !trusted(c,WINDOW,Binder.getCallingUid()))
            throw new SecurityException("Companion only");
        if("map".equals(method)){
            Bundle result=new Bundle();
            if(arg!=null&&!expected.isEmpty()&&arg.startsWith(expected+"/"))result.putByteArray("data",cityMaps.get(arg));
            return result;
        }
        if(!"poll".equals(method))throw new SecurityException("Unknown method");
        synchronized (JourneyLink.class) {
            long now=SystemClock.elapsedRealtime();
            boolean fresh=now-published<MAX_PACKET_AGE_MS;
            if(fresh&&!expected.isEmpty() && expected.equals(arg)){
                heartbeat=now;
                windowProcess=extras==null?null:extras.getBinder("window");
            }
            Bundle b=new Bundle();b.putString("snapshot",fresh?packet:"");return b;
        }
    }
    public static synchronized void publish(String id,String data){
        if(!id.equals(expected)){windowProcess=null;heartbeat=0;expected=id;cityMaps.clear();Log.i("JourneyLink",id.isEmpty()?"Journey ended":"Journey published");}
        packet=data;published=SystemClock.elapsedRealtime();
    }
    public static void stage(String id,String city,String payload){
        if(!expected.equals(id)||id.isEmpty()||!city.matches("[A-Z]{3}")||payload.length()>460000)return;
        cityMaps.put(id+"/"+city,android.util.Base64.decode(payload,android.util.Base64.NO_WRAP));
    }
    public static String surface(Activity a,String id,String city){
        if(!WINDOW.equals(a.getPackageName()))return "";
        try{
            if(!trusted(a,MAIN,a.getPackageManager().getApplicationInfo(MAIN,0).uid))return "";
            Bundle b=a.getContentResolver().call(HOST,"map",id+"/"+city,null);
            byte[] data=b==null?null:b.getByteArray("data");
            return data==null?"":android.util.Base64.encodeToString(data,android.util.Base64.NO_WRAP);
        }catch(Exception e){Log.w("JourneyLink","Local city fallback",e);return "";}
    }
    public static synchronized boolean alive(){
        // A process killed outside Unity loses its Binder immediately. Keep the
        // heartbeat timeout too, for a hidden/paused Activity with a live process.
        return heartbeat>0 && (windowProcess==null || windowProcess.isBinderAlive())
                && SystemClock.elapsedRealtime()-heartbeat<3500;
    }
    public static boolean launch(Activity a){
        try{
            if(!MAIN.equals(a.getPackageName()))return false;
            PackageManager pm=a.getPackageManager();
            if(!trusted(a,WINDOW,pm.getApplicationInfo(WINDOW,0).uid))return false;
            if(expected.isEmpty() || packet.isEmpty())return false;
            // The companion has no launcher entry. Only a signature-authorized host can open it.
            Intent i=new Intent(MAIN+".SHOW_WINDOW").setClassName(WINDOW,"com.unity3d.player.SpatialAdapterPlayerActivity");
            if(i.resolveActivityInfo(pm,0)==null)return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP|
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS|Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
            a.runOnUiThread(()->{try{a.startActivity(i);Log.i("JourneyLink","Window activity launched");}catch(Exception ex){Log.w("JourneyLink","Window unavailable",ex);}});
            return true;
        }catch(Exception ignored){return false;}
    }
    public static String sample(Activity a,String ack){
        if(!WINDOW.equals(a.getPackageName()))return "";
        if(polling.compareAndSet(false,true))worker.execute(()->{
            try{
                PackageManager pm=a.getPackageManager();
                if(!trusted(a,MAIN,pm.getApplicationInfo(MAIN,0).uid))return;
                if(a.isFinishing() || a.isDestroyed())return;
                Bundle token=new Bundle();
                token.putBinder("window",processToken);
                Bundle b=a.getContentResolver().call(HOST,"poll",ack,token);
                if(b!=null){incoming=b.getString("snapshot","");received=SystemClock.elapsedRealtime();}
            }catch(Exception ignored){}finally{polling.set(false);}
        });
        return SystemClock.elapsedRealtime()-received<4500?incoming:"";
    }
    public static void closeWindow(Activity a){
        if(WINDOW.equals(a.getPackageName()))a.runOnUiThread(a::finishAndRemoveTask);
    }
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){throw new SecurityException();}
    public String getType(Uri uri){return null;}
    public Uri insert(Uri uri,ContentValues values){throw new SecurityException();}
    public int update(Uri uri,ContentValues values,String sel,String[] args){throw new SecurityException();}
    public int delete(Uri uri,String sel,String[] args){throw new SecurityException();}
}
