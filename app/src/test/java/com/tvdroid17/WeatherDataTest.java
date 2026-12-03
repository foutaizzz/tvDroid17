package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.Test;

public class WeatherDataTest {
    @Test public void parsesAndRefreshesAValidSnapshot() throws Exception {
        ZoneId zone = ZoneId.of("Europe/Paris");
        long now = System.currentTimeMillis();
        WeatherData data = WeatherData.parse(json(LocalDate.now(zone).toString(), 2, 12.4, 15.8, 7.2), now, zone);
        assertEquals(12.4, data.temperature, 0.001);
        assertEquals(15.8, data.high, 0.001);
        assertEquals(7.2, data.low, 0.001);
        assertEquals(2, data.code);
        assertTrue(data.usable(now));
        assertTrue(data.fresh(now));
        assertFalse(data.fresh(now + WeatherData.REFRESH_MS));
    }

    @Test public void forecastDateUsesTheConfiguredZone() throws Exception {
        long now = Instant.parse("2024-01-02T02:00:00Z").toEpochMilli();
        String json = json("2024-01-02", 0, 10, 14, 5);
        assertTrue(WeatherData.parse(json, now, ZoneId.of("Europe/Paris")).usable(now));
        assertFalse(WeatherData.parse(json, now, ZoneId.of("America/New_York")).usable(now));
    }

    @Test(expected = org.json.JSONException.class)
    public void inconsistentDailyTemperaturesAreRejected() throws Exception {
        ZoneId zone = ZoneId.of("Europe/Paris");
        WeatherData.parse(json(LocalDate.now(zone).toString(), 0, 10, 4, 12),
                System.currentTimeMillis(), zone);
    }

    private static String json(String date, int code, double temperature, double high, double low) {
        return "{\"current\":{\"temperature_2m\":" + temperature
                + ",\"weather_code\":" + code + ",\"is_day\":1},"
                + "\"daily\":{\"time\":[\"" + date + "\"],"
                + "\"temperature_2m_max\":[" + high + "],"
                + "\"temperature_2m_min\":[" + low + "]}}";
    }
}
