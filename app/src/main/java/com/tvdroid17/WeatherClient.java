package com.tvdroid17;

import android.content.Context;
import android.content.SharedPreferences;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import android.net.Uri;
import java.time.ZoneId;
import java.util.concurrent.ScheduledFuture;

/** Configured city, HTTPS and bounded responses. Only the small last successful JSON is cached. */
final class WeatherClient implements AutoCloseable {
    private static final long DEADLINE_MS = 12_000L;
    private final String requestUrl;
    private final ZoneId timezone;
    private final SharedPreferences cache;
    private volatile boolean closed;
    private volatile HttpURLConnection active;
    WeatherClient(Context context){
        String latitude=context.getString(R.string.weather_latitude);
        String longitude=context.getString(R.string.weather_longitude);
        String configured=context.getString(R.string.weather_timezone);
        ZoneId zone;
        try{
            zone=ZoneId.of(configured);
        }catch(RuntimeException invalid){
            // An invalid configured zone must not crash the screensaver; fall back to the device zone.
            android.util.Log.w("TvHomeWeather","Invalid weather_timezone '"+configured+"', using the device zone");
            try{zone=ZoneId.systemDefault();}catch(RuntimeException alsoInvalid){zone=ZoneId.of("UTC");}
            configured=zone.getId();
        }
        this.timezone=zone;
        requestUrl="https://api.open-meteo.com/v1/forecast?latitude="+Uri.encode(latitude)
                +"&longitude="+Uri.encode(longitude)
                +"&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min"
                +"&timezone="+Uri.encode(configured)+"&forecast_days=1";
        cache=context.getSharedPreferences("weather_"+latitude+"_"+longitude,Context.MODE_PRIVATE);
    }
    WeatherData cached(){
        try{WeatherData data=WeatherData.parse(cache.getString("json",""),cache.getLong("at",0),timezone);return data.usable(System.currentTimeMillis())?data:null;}
        catch(Exception invalid){return null;}
    }
    WeatherData fetch()throws Exception{
        if(closed)throw new java.io.IOException("Closed");
        HttpURLConnection connection=(HttpURLConnection)new URL(requestUrl).openConnection();active=connection;
        long deadline=System.nanoTime()+DEADLINE_MS*1_000_000L;
        ScheduledFuture<?> watchdog=HttpWatchdog.disconnectAfter(connection,DEADLINE_MS);
        try{
            if(closed)throw new java.io.IOException("Closed");
            connection.setConnectTimeout(remainingTimeout(deadline,8000));
            connection.setReadTimeout(remainingTimeout(deadline,8000));
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept","application/json");
            if(connection.getResponseCode()!=200)throw new java.io.IOException("Weather unavailable");
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            try(InputStream input=connection.getInputStream()){
                byte[] buffer=new byte[2048];int count;
                while(true){
                    connection.setReadTimeout(remainingTimeout(deadline,8000));
                    count=input.read(buffer);
                    if(count==-1)break;
                    if(closed||Thread.currentThread().isInterrupted())throw new java.io.IOException("Cancelled");
                    if(System.nanoTime()>=deadline)throw new java.io.IOException("Weather response deadline exceeded");
                    if(output.size()+count>32768)throw new java.io.IOException("Oversized weather response");
                    output.write(buffer,0,count);
                }
            }
            String json=new String(output.toByteArray(),StandardCharsets.UTF_8);
            long now=System.currentTimeMillis();WeatherData result=WeatherData.parse(json,now,timezone);
            if(!result.usable(now))throw new java.io.IOException("Outdated forecast");
            if(closed)throw new java.io.IOException("Cancelled");
            cache.edit().putString("json",json).putLong("at",now).apply();return result;
        }finally{watchdog.cancel(false);connection.disconnect();active=null;}
    }
    private static int remainingTimeout(long deadline,int maximum)throws java.io.IOException{
        long remaining=deadline-System.nanoTime();
        if(remaining<=0)throw new java.io.IOException("Weather response deadline exceeded");
        long millis=Math.max(1L,(remaining+999_999L)/1_000_000L);
        return (int)Math.min(maximum,millis);
    }
    @Override public void close(){closed=true;HttpURLConnection connection=active;if(connection!=null)connection.disconnect();}
}
