package com.company.platform.portal;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 首页语句的账号偏好。身份和写入所需的 CSRF 均由平台 HTTP 边界核验。 */
@RestController
@RequestMapping("/api/v1/portal/home/quote-preferences")
public class HomeQuotePreferencesController {
    /** 账号偏好表使用参数化查询，写入前在同一事务内重验身份。 */
    private final Sql db;
    private final IdentityService identity;

    public HomeQuotePreferencesController(Sql db, IdentityService identity) {
        this.db = db;
        this.identity = identity;
    }

    /** 登录员工读取本人偏好。首次读取返回网络随机与空清单，失效会话由平台返回 401。 */
    @GetMapping
    public Map<String,Object> read(@RequestAttribute(HttpBoundary.ACTOR) Actor actor, HttpServletRequest request) {
        var row = db.one("SELECT mode,personal_quotes,fixed_quote FROM portal.home_quote_preferences WHERE user_id=?",
                actor.userId());
        var preferences = row == null ? Sql.map("mode", "online", "personalQuotes", List.of(), "fixedQuote", "")
                : Sql.view(row, "mode,personal_quotes,fixed_quote");
        return ApiController.envelope("OK", "操作成功", preferences, ApiController.requestId(request));
    }

    /** 登录员工整体替换自己的偏好。清单限 50 条，每句限 120 个 UTF-16 单元，校验失败返回 400 并保留旧值。 */
    @PutMapping
    @Transactional
    public Map<String,Object> save(@RequestAttribute(HttpBoundary.ACTOR) Actor actor,
                                   @RequestBody Map<String,Object> body, HttpServletRequest request) {
        Inputs.only(body, "mode", "personalQuotes", "fixedQuote");
        String mode = Inputs.choice(body.get("mode"), "online", "fixed", "personal", "mixed");
        if (!(body.get("personalQuotes") instanceof List<?> entries) || entries.size() > 50)
            throw ApiFault.invalid("个人清单最多保存 50 条句子");

        // 使用插入顺序保存清单，去除首尾空白后再检查重复。
        var quotes = new LinkedHashSet<String>();
        for (var entry : entries) {
            String text = quoteText(entry);
            if (text.isEmpty() || !quotes.add(text)) throw ApiFault.invalid("个人清单内的句子不能为空或重复");
        }
        if (!mode.equals("online") && quotes.isEmpty()) throw ApiFault.invalid("请先添加个人句子");
        String fixed = quoteText(body.get("fixedQuote"));
        if (!fixed.isEmpty() && !quotes.contains(fixed)) throw ApiFault.invalid("固定句子须来自个人清单");
        if (fixed.isEmpty() && !quotes.isEmpty()) fixed = quotes.getFirst();

        identity.lockActor(actor);
        db.update("""
                INSERT INTO portal.home_quote_preferences(user_id,mode,personal_quotes,fixed_quote)
                VALUES(?,?,ARRAY(SELECT jsonb_array_elements_text(?::jsonb)),?)
                ON CONFLICT(user_id) DO UPDATE SET mode=EXCLUDED.mode,
                    personal_quotes=EXCLUDED.personal_quotes,fixed_quote=EXCLUDED.fixed_quote
                """, actor.userId(), mode, Crypto.json(quotes), fixed);
        var preferences = Sql.map("mode", mode, "personalQuotes", List.copyOf(quotes), "fixedQuote", fixed);
        return ApiController.envelope("OK", "操作成功", preferences, ApiController.requestId(request));
    }

    /** 用浏览器的字符串长度计量上限，并在入库前拒绝 PostgreSQL 无法存储的空字符及无效 Unicode。 */
    private static String quoteText(Object value) {
        if (!(value instanceof String text)) throw ApiFault.invalid("句子必须是文本");
        // 从两端各扫描一次，与前端 trim 一致，保留句子内部空白。
        int first = 0, end = text.length();
        while (first < end && edgeSpace(text.charAt(first))) first++;
        while (end > first && edgeSpace(text.charAt(end - 1))) end--;
        String normalized = text.substring(first, end);
        if (normalized.length() > 120 || normalized.indexOf(0) >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(normalized))
            throw ApiFault.invalid("句子最多 120 个字符，且须为有效文本");
        return normalized;
    }

    /** ECMAScript 的空白与换行集合还包含不换行空格和零宽不换行空格。 */
    private static boolean edgeSpace(char value) {
        return Character.isSpaceChar(value) || (value >= '\t' && value <= '\r') || value == '\uFEFF';
    }
}
