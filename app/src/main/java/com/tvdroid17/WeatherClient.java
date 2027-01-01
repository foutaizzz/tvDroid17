package com.tvdroid17;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.time.ZoneId;

/** Configured city, HTTPS and bounded responses. Only the small last successful JSON is cached. */
final class WeatherClient implements AutoCloseable {
    private static final long DEADLINE_MS = 12_000L;
    private final String requestUrl;
    private final ZoneId timezone;
    private final SharedPreferences cache;
    private final HttpSupport http = new HttpSupport();
    private volatile boolean closed;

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
        HttpSupport.Options options=HttpSupport.Options.of("Weather")
                .deadline(DEADLINE_MS)
                .maxBytes(32_768)
                .accept("application/json")
                .connectMax(8_000)
                .readMax(8_000)
                .followRedirects(false)
                .probe(()->closed||Thread.currentThread().isInterrupted());
        HttpSupport.Response response=http.execute(requestUrl,options);
        if(closed)throw new java.io.IOException("Cancelled");
        if(response.status!=200)throw new java.io.IOException("Weather unavailable");
        String json=new String(response.bytes,java.nio.charset.StandardCharsets.UTF_8);
        long now=System.currentTimeMillis();WeatherData result=WeatherData.parse(json,now,timezone);
        if(!result.usable(now))throw new java.io.IOException("Outdated forecast");
        if(closed)throw new java.io.IOException("Cancelled");
        cache.edit().putString("json",json).putLong("at",now).apply();return result;
    }
    @Override public void close(){closed=true;http.cancel();}
}
