package com.company.platform.community;

import com.company.platform.ApiFault;
import com.company.platform.Sql;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/** 社区词库与投稿采用同一规范化过程，原文只用于经审核的正式展示。 */
@Component
public class CommunityText {
    /** 每次提交读取当前生效词，管理员维护后立即影响后续提交。 */
    private final Sql db;

    public CommunityText(Sql db) {
        this.db = db;
    }

    /** 统一全半角、大小写和常见分隔符，保留各语言文字、数字和组合标记。 */
    public static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}\\p{M}]+", "");
    }

    /** 按各个独立输入字段匹配，避免标题结尾和首个选项开头误拼成另一个词。 */
    public List<String> matches(List<String> parts) {
        var fields = parts.stream().map(CommunityText::normalize).toList();
        return db.rows("SELECT term,normalized_term FROM portal.community_term WHERE enabled ORDER BY id")
                .stream().filter(term -> fields.stream().anyMatch(value -> value.contains((String) term.get("normalized_term"))))
                .map(term -> (String) term.get("term")).toList();
    }

    /** 纯文字须能安全写入 PostgreSQL，按浏览器 UTF-16 长度限制，空白及损坏的输入返回 400。 */
    static String text(Object raw, int max, String label) {
        if (!(raw instanceof String value) || value.isBlank() || value.length() > max
                || value.indexOf(0) >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw ApiFault.invalid(label + "须为非空文字，最多 " + max + " 个字符");
        return value.strip();
    }

    /** 对员工不暴露具体词条；失败发生在正文、附件及投票选项写入之前。 */
    public void requireAllowed(List<String> fields) {
        if (!matches(fields).isEmpty())
            throw new ApiFault(422, "COMMUNITY_TERM_BLOCKED", "内容含有受限词语，请调整后重新提交");
    }
}
