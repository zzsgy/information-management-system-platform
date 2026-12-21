package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/** 首页表情只接收约十公里的区域网格，不记录精确位置，不向气象服务传递员工信息。 */
@RestController
public class HomeWeatherController {
    /** 网格索引为经纬度乘十取整。缓存仅保留逐小时天气现象和下次允许查询时间。 */
    private record Cell(int lat, int lon) {}
    private record Forecast(Map<Long,String> hours,long expires) {}
    private final Map<Cell,Forecast> cache=new HashMap<>();
    /** 全站两次外联至少间隔 200 毫秒，未命中时不排队等待。 */
    private final AtomicLong next=new AtomicLong();

    /** 登录后按城市附近的区域查询预报。无定位、限流或上游故障时返回空值，前端展示时段表情。 */
    @GetMapping("/api/v1/portal/home/weather")
    public Object weather(@RequestParam Map<String,String> params,HttpServletRequest request) {
        OfficeWorkController.actor(request);
        Inputs.only(params,"lat","lon");
        var cell=new Cell(Inputs.integer(Inputs.text(params,"lat",5),0,-900,900),
                Inputs.integer(Inputs.text(params,"lon",5),0,-1800,1800));
        long now=System.currentTimeMillis();
        Forecast forecast;
        boolean refresh=false;
        synchronized(cache) {
            cache.values().removeIf(value->value.expires<=now);
            forecast=cache.get(cell);
            long allowed=next.get();
            if (forecast==null && cache.size()<512 && now>=allowed && next.compareAndSet(allowed,now+200)) {
                refresh=true;
                cache.put(cell,new Forecast(Map.of(),now+600000));
            }
        }
        if(refresh) {
            try {
                forecast=fetch(cell,now);
                synchronized(cache) { cache.put(cell,forecast); }
            } catch (IOException | IllegalArgumentException | DateTimeException | tools.jackson.core.JacksonException unavailable) {
                // 不记录带坐标的外联地址，失败结果缓存在区域级别。
            }
        }
        String kind=forecast==null?null:forecast.hours.get(now/3600000);
        return ApiController.envelope("OK","查询成功",kind,ApiController.requestId(request));
    }

    /** 固定气象服务地址。限制超时、响应体积及重定向，至少缓存三小时并尊重服务端的过期时间。 */
    private static Forecast fetch(Cell cell,long now) throws IOException {
        var url=URI.create("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat="+cell.lat/10.0+"&lon="+cell.lon/10.0);
        var connection=(HttpsURLConnection)url.toURL().openConnection();
        connection.setRequestProperty("User-Agent","BioLinkPortal/1.0 github.com/zzsgy/information-management-system-platform");
        connection.setConnectTimeout(3000);
        connection.setReadTimeout(4500);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode()!=200) throw new IOException();
            try (var stream=connection.getInputStream()) {
                byte[] bytes=stream.readNBytes(524289);
                if (bytes.length>524288) throw new IOException();
                Map<Long,String> hours=new HashMap<>();
                for(var row:Crypto.JSON.readTree(bytes).path("properties").path("timeseries")) {
                    var symbol=row.path("data").path("next_1_hours").path("summary").path("symbol_code");
                    if(symbol.isString()) hours.put(Instant.parse(row.path("time").asString()).getEpochSecond()/3600,
                            condition(symbol.asString()));
                }
                return new Forecast(hours,Math.max(now+10800000,connection.getExpiration()));
            }
        } finally { connection.disconnect(); }
    }

    /** 外部代码转换为本地表情白名单，不转发原始响应。 */
    static String condition(String symbol) {
        if(symbol.contains("thunder")) return "storm";
        if(symbol.contains("snow") || symbol.contains("sleet")) return "snow";
        if(symbol.contains("rain")) return "rain";
        if(symbol.contains("fog")) return "fog";
        if(symbol.contains("cloud")) return "cloud";
        return "clear";
    }
}
