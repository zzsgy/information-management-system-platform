package com.company.platform.portal;

import com.company.platform.ApiController;
import com.company.platform.Crypto;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/** 登录员工的公共语录入口。外部服务只接收固定的励志分类请求。 */
@RestController
public class HomeQuoteController {
    /** 古诗词·一言的励志分类，响应包含诗句、原作及作者。 */
    private static final URI SOURCE = URI.create("https://v1.jinrishici.com/rensheng/lizhi.json");
    /** 全站共享最近的公共诗句。并发刷新时从中抽取，避免集中请求上游。 */
    private final List<Quote> recent = new ArrayList<>();
    /** 下次允许外联的毫秒时间戳。争用时直接读取缓存，首页不用等待其他员工。 */
    private final AtomicLong nextRequest = new AtomicLong();

    /** 对外仅返回纯文本内容与出处。 */
    public record Quote(String text, String source) {}

    /** /api/v1 统一会话边界负责鉴权；无需输入参数，离线且无缓存时 data 为 null，客户端可用内置词。 */
    @GetMapping("/api/v1/portal/home/quote")
    public Map<String,Object> quote(HttpServletRequest request) {
        long now = System.currentTimeMillis();
        long next = nextRequest.get();
        // 请求期间只允许一个线程外联，完成后至少间隔一秒再访问公共服务。
        if (now >= next && nextRequest.compareAndSet(next, Long.MAX_VALUE)) {
            try {
                Quote fresh = fetch();
                synchronized (recent) {
                    recent.remove(fresh);
                    recent.add(fresh);
                    if (recent.size() > 32) recent.remove(0);
                }
                return response(fresh, request);
            } catch (IOException | IllegalArgumentException | tools.jackson.core.JacksonException unavailable) {
                // 网络异常或响应格式变化只影响本次在线取句。
            } finally {
                nextRequest.set(System.currentTimeMillis() + 1000);
            }
        }
        synchronized (recent) {
            Quote cached = recent.isEmpty() ? null : recent.get(ThreadLocalRandom.current().nextInt(recent.size()));
            return response(cached, request);
        }
    }

    /** 设置连接及读取超时，限制正文大小，不转发登录凭据、客户端地址或个人设置。 */
    private Quote fetch() throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) SOURCE.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2500);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("语录服务暂不可用");
            try (InputStream body = connection.getInputStream()) {
                byte[] bytes = body.readNBytes(8193);
                if (bytes.length > 8192) throw new IOException("语录响应过长");
                JsonNode quote = Crypto.JSON.readTree(bytes);
                String text = field(quote, "content", 120);
                String author = field(quote, "author", 40);
                String origin = field(quote, "origin", 80);
                return new Quote(text, author + "《" + origin + "》");
            }
        } finally {
            connection.disconnect();
        }
    }

    /** 仅采用长度合规的非空文本字段，避免把服务错误页当作鼓励词。 */
    private static String field(JsonNode quote, String key, int limit) throws IOException {
        JsonNode value = quote == null ? null : quote.get(key);
        String text = value != null && value.isString() ? value.asString().strip() : "";
        if (text.isEmpty() || text.length() > limit) throw new IOException("语录字段无效");
        return text;
    }

    /** 使用现有 API 信封并保留本站请求号。 */
    private Map<String,Object> response(Quote quote, HttpServletRequest request) {
        return ApiController.envelope("OK", "操作成功", quote, ApiController.requestId(request));
    }
}
