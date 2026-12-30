package com.company.platform.community;

import com.company.platform.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 不依赖数据库的问卷规则回归。 */
class PollSheetTest {
    /** 构造待发布问卷，所有题干和选项应送审。 */
    private Map<String,Object> form() {
        return Sql.map("formKind","SURVEY","frequency","ONCE","visibility","AFTER","questions",List.of(
                Sql.map("id","q1","title","参加吗","type","SINGLE","required",true,"options",List.of("是","否")),
                Sql.map("id","q2","title","喜欢什么","type","MULTI","required",true,"min",2,"max",3,
                        "options",List.of("A","B","C"),"ifId","q1","ifValue","是")));
    }
    /** 选项顺序改变允许重试，缺题、隐藏题、跨题和重复选项均拒绝。 */
    @Test void enforceWholeSubmission() {
        var fields=new ArrayList<String>();
        var sheet=PollSheet.prepare(form(),fields);
        assertTrue(fields.containsAll(List.of("参加吗","喜欢什么","A")));
        var yes=List.of("是");
        var no=List.of("否");
        assertEquals(Map.of("q1",no),PollSheet.validate(sheet,Map.of("q1",no)));
        for(var invalid:List.of(Map.of(),Map.of("q1",yes),Map.of("q1",no,"q2",List.of("A","B")),
                Map.of("q1",yes,"q2",List.of("A","A")),Map.of("q1",yes,"q2",List.of("A","D")),
                Map.of("q1",yes,"q2",List.of("A")),Map.of("q1",no,"q4",List.of("x"))))
            assertThrows(ApiFault.class,()->PollSheet.validate(sheet,invalid));
        assertEquals(List.of("A","B"),PollSheet.validate(sheet,Map.of("q1",yes,"q2",List.of("B","A"))).get("q2"));
    }
    /** 部门范围只能用于名册题，未开放补项时不可指定私密策略。 */
    @Test void requireVerifiedDirectory() {
        var form=form();
        var q=PollSheet.questions(form).getFirst();
        q.put("scope","OTHER");
        q.put("candidate","PERSON");
        assertThrows(ApiFault.class,()->PollSheet.prepare(form,new ArrayList<>()));
        q.put("directory",true);
        q.put("privacy","CHOICE");
        assertThrows(ApiFault.class,()->PollSheet.prepare(form,new ArrayList<>()));
        q.put("open",true);
        var sheet=PollSheet.prepare(form,new ArrayList<>());
        assertEquals("OTHER",PollSheet.questions(sheet).getFirst().get("scope"));
        q.put("candidate","TEXT");
        assertThrows(ApiFault.class,()->PollSheet.prepare(form,new ArrayList<>()));
    }

    /** 只记录本次真正选择的私密补项，公开同名项不能改变本人已提交票的性质。 */
    @Test void markOnlySelectedPrivateChoices() {
        var sheet=PollSheet.prepare(form(),new ArrayList<>());
        PollSheet.questions(sheet).getLast().put("privateOptions",List.of("A","C"));
        var answers=PollSheet.validate(sheet,Map.of("q1",List.of("是"),"q2",List.of("A","B")));
        assertEquals(Map.of("q2",List.of("A")),SheetOptions.confidential(sheet,answers));
    }

    /** 无可投人员时免答。伪造隐藏题的答案应拒绝整张答卷。 */
    @Test void skipUnanswerable() {
        var sheet=PollSheet.prepare(form(),new ArrayList<>());
        PollSheet.questions(sheet).getLast().put("unavailable",true);
        var first=Map.of("q1",List.of("是"));
        assertEquals(first,PollSheet.validate(sheet,first));
        assertThrows(ApiFault.class,()->PollSheet.validate(sheet,Map.of("q1",List.of("是"),"q2",List.of("A","B"))));
    }
    /** 矩阵每行可选同一列，排序则须保留顺序，日期和评分分别检查边界。 */
    @Test void validateKinds() {
        var form=form();
        form.put("questions",List.of(
                Sql.map("id","q1","title","排序","type","RANK","options",List.of("甲","乙")),
                Sql.map("id","q2","title","矩阵","type","MATRIX","rows",List.of("甲","乙"),"options",List.of("好","差")),
                Sql.map("id","q3","title","日期","type","DATE"),Sql.map("id","q4","title","评分","type","RATING"),
                Sql.map("id","q5","title","推荐度","type","NPS"),Sql.map("id","q6","title","金额","type","NUMBER")));
        var sheet=PollSheet.prepare(form,new ArrayList<>());
        var valid=Map.of("q1",List.of("乙","甲"),"q2",List.of("好","好"),"q3",List.of("2028-02-29"),
                "q4",List.of("5"),"q5",List.of("0"),"q6",List.of("3.0"));
        assertEquals(valid,PollSheet.validate(sheet,valid));
        for(var invalid:List.of(Map.of("q1",List.of("乙")),Map.of("q2",List.of("好")),Map.of("q3",List.of("2027-02-29")),
                Map.of("q4",List.of("0")),Map.of("q5",List.of("11")),Map.of("q6",List.of("3e2"))))
            assertThrows(ApiFault.class,()->PollSheet.validate(sheet,invalid));
    }
    /** 禁止前向依赖、重复编号和全半角重名选项。 */
    @Test void invalidDefinitions() {
        for(String field:List.of("ifId","id","options")) {
            var form=form();
            var q=PollSheet.questions(form).get(1);
            q.put(field,switch(field) {case "ifId" -> "q3";case "id" -> "q1";default -> List.of("Ａ","a","C");});
            assertThrows(ApiFault.class,()->PollSheet.prepare(form,new ArrayList<>()));
        }
    }
}
