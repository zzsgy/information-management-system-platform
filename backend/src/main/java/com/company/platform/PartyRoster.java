package com.company.platform;

import com.company.platform.intake.ImportWorkbook;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

/** 支部党员和发展人员名册。普通使用者沿用本人列表，管理者才可打开原始字段、维护和导入。 */
@RestController
@RequestMapping("/api/v1/office/roster/{section}")
public class PartyRoster {
    /** 图示列顺序供列表、表单与 Excel 共用；工号另作账号关联键。 */
    static final List<String> COLUMNS=List.of(
        "身份","序号","姓名","性别","民族","身份证号码","出生年月","年龄",
        "联系电话","家庭具体地址","籍贯","户口性质","学历","毕业学校","专业",
        "职务","申请入党时间","确定入党积极分子时间","参加积极分子培训时间","积极分子结业证时间",
        "拟确定发展对象时间","确定为发展对象时间","支部发展对象公示时间","发展对象上级备案时间",
        "发展对象结业证时间","支部接收为预备党员时间","预备党员上级备案时间","预备党员转正时间",
        "培养联系人／入党介绍人","所在支部","备注");
    /** 与培养历程的阶段代码按序对应。 */
    private static final List<String> LABELS=List.of("入党申请人","入党积极分子","发展对象","预备党员","正式党员");
    private final Sql db;
    private final IdentityService identity;
    private final Audit audit;
    private final OfficeService service;

    /** 注入任职复核、审计和发展建档流程。 */
    public PartyRoster(Sql db, IdentityService identity, Audit audit, OfficeService service) {
        this.db=db; this.identity=identity; this.audit=audit; this.service=service;
    }

    /** 表名只来源于两项明确的管理权。 */
    private static String table(Actor actor,String section) {
        if (!Set.of("members","development").contains(section)) throw ApiFault.hidden();
        if (!OfficeArea.of(section).access(actor)) throw ApiFault.denied();
        return section.equals("members") ? "portal.party_member" : "portal.party_profile";
    }

    /** 从白名单重新构造输出。普通读取不传回完整证件、住址、电话。姓名和阶段以账号及历史记录为准。 */
    static Map<String,String> fields(Map<String,Object> row,boolean masked) {
        var raw=Crypto.JSON.readTree((String)row.get("fields"));
        var values=new LinkedHashMap<String,String>();
        for (String key:COLUMNS) {
            var value=raw.get(key);
            if (value!=null && value.isString()) values.put(key,value.asString());
        }
        values.put("姓名",(String)row.get("name"));
        values.put("身份",row.containsKey("stage") ? LABELS.get(OfficeService.STAGES.indexOf(row.get("stage"))) : "正式党员");
        if(masked) {
            for(String key:List.of("身份证号码","联系电话","家庭具体地址")) {
                String text=values.getOrDefault(key,"");
                if (!text.isBlank()) values.put(key,key.equals("家庭具体地址") || text.length()<8 ? "****" : "****"+text.substring(text.length()-4));
            }
        }
        return values;
    }

    /** 每次原文读取均复核管理权限并记录审计，不将字段内容写入日志。 */
    @GetMapping("/{id}")
    @Transactional
    public Object detail(@PathVariable String section,@PathVariable UUID id,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        String table=table(actor,section);
        identity.lockActor(actor);
        String stage=section.equals("development")
                ? ",(SELECT stage FROM portal.party_record WHERE profile_id=p.id AND version=p.version) AS stage" : ",p.stage";
        var row=db.required("SELECT u.name,p.fields::text AS fields,p.details_version"+stage+
                " FROM "+table+" p JOIN iam.user_account u ON u.id=p.user_id WHERE p.id=?"+active(section),id);
        audit.event(actor.userId(),"PLATFORM",OfficeArea.of(section).name(),id,"PARTY_RECORD_VIEW","SUCCEEDED",ApiController.requestId(request));
        return ApiController.envelope("OK","读取成功",Sql.map("fields",fields(row,false),"version",row.get("details_version")),ApiController.requestId(request));
    }

    /** 归入支部后，原发展档案及历史仅供留存，禁止使用旧链接继续查改。 */
    private static String active(String section) {
        return section.equals("development") ? " AND NOT EXISTS (SELECT 1 FROM portal.party_member m WHERE m.user_id=p.user_id)" : "";
    }

    /** 工作簿列名标明必填项，解析时仍映射到稳定字段。 */
    static List<String> headers(String section) {
        var labels=new ArrayList<>(columns(section));
        if(section.equals("members")){
            labels.set(0,"工号|工号（选填，重名必填）");
            labels.set(labels.indexOf("姓名"),"姓名|姓名（必填）");
        }
        return labels;
    }

    /** 工号首列，发展表末尾额外提供初次登记日期及培养记录。 */
    private static List<String> columns(String section) {
        var columns=new ArrayList<String>();
        columns.add("工号"); columns.addAll(COLUMNS);
        if (section.equals("development")) columns.addAll(List.of("记录日期","培养记录"));
        return columns;
    }

    /** 两份模板附独立类型标记，避免把发展人员误导入正式党员名册。 */
    @GetMapping("/template")
    public ResponseEntity<byte[]> template(@PathVariable String section,HttpServletRequest request) {
        table(OfficeWorkController.actor(request),section);
        byte[] sheet=ImportWorkbook.meetingWorkbook(section.equals("members")?"支部党员":"党员发展",
                "PARTY-2-"+section,headers(section),List.of());
        return ResponseEntity.ok().header("Content-Type",ImportWorkbook.MEDIA)
                .header("Content-Disposition","attachment; filename=party-"+section+".xlsx").body(sheet);
    }

    /** 支部名册按唯一姓名关联，重名须有工号。发展名册沿用工号关联，禁止静默选中同名员工。 */
    private Map<String,Object> person(Map<String,Object> input,boolean members) {
        String number=Objects.toString(input.get("工号"),"").strip();
        String name=Objects.toString(input.get("姓名"),"").strip();
        if (members && name.isEmpty()) throw ApiFault.invalid("姓名必填");
        if (!members && number.isEmpty()) throw ApiFault.invalid("工号必填");
        if (name.length()>128 || number.length()>64) throw ApiFault.invalid("姓名或工号过长");
        // 锁定匹配的员工，防止并行导入、建档、账号变更造成双重关联。
        var rows=db.rows("""
            SELECT id,name,job_title,mobile_phone FROM iam.user_account
            WHERE status='ACTIVE' AND NOT it_shared_account AND
            """+(number.isEmpty()?"name=?":"employee_no=?")+" ORDER BY id LIMIT 2 FOR UPDATE",number.isEmpty()?name:number);
        if(rows.isEmpty()) throw ApiFault.invalid("未找到对应的在职员工，请核对姓名或工号");
        if(rows.size()>1) throw ApiFault.invalid("存在同名员工，请补充工号");
        var row=rows.getFirst();
        if (!name.isEmpty() && !row.get("name").equals(name)) throw ApiFault.invalid("姓名与工号不符");
        return row;
    }

    /** 仅创建时补齐空白，之后名册中的手填、导入或清空均不会被公司名片覆盖。 */
    static void fillMissing(Map<String,Object> input,Map<String,Object> employee) {
        for(var field:Map.of("联系电话","mobile_phone","职务","job_title").entrySet()) {
            String value=Objects.toString(employee.get(field.getValue()),"").strip();
            if(!value.isEmpty() && Objects.toString(input.get(field.getKey()),"").isBlank()) input.put(field.getKey(),value);
        }
    }

    /** 兼容旧表中正式党员的不同写法，不允许将其他发展阶段写入支部名册。 */
    static String memberStage(String label) {
        return switch(label) {
            case "预备党员","中共预备党员" -> "PROBATION";
            case "", "正式党员","党员","中共党员","中共正式党员" -> "MEMBER";
            default -> throw ApiFault.invalid("支部党员身份应为正式党员或预备党员");
        };
    }

    /** 日期统一为标准年月或日期；数字日期支持 Excel 1900 日期系统。 */
    static String date(String value, boolean month) {
        try {
            String normalized=value.replace('年','-').replace('月','-').replace("日","").replace('/','-').replace('.','-').replaceFirst("-$","");
            if (normalized.matches("[0-9]{5}")) normalized=LocalDate.of(1899,12,30).plusDays(Long.parseLong(normalized)).toString();
            String[] parts=normalized.split("-");
            if (parts.length!=3 && !(month && parts.length==2)) throw new IllegalArgumentException();
            LocalDate parsed=LocalDate.of(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),parts.length==3?Integer.parseInt(parts[2]):1);
            if (parsed.getYear()<1900 || parsed.getYear()>9999) throw new IllegalArgumentException();
            return month ? YearMonth.from(parsed).toString() : parsed.toString();
        } catch (IllegalArgumentException | DateTimeException bad) {
            throw ApiFault.invalid(month?"出生年月请填写 YYYY-MM":"日期请填写 YYYY-MM-DD");
        }
    }

    /** 只接收表头中的业务字段，不复制工号姓名。证件号按文本保存，拦截被 Excel 截断的数字。 */
    private static String validate(Map<String,Object> input) {
        var values=new LinkedHashMap<String,String>();
        for(String key:COLUMNS) {
            if (!input.containsKey(key) || key.equals("姓名") || key.equals("身份")) continue;
            if (!(input.get(key) instanceof String text)) throw ApiFault.invalid(key+"请使用文本");
            if (text.isBlank()) {
                // 编辑时显式清空该列；未提交的列保留原值。
                if (input.containsKey("version")) values.put(key,"");
                continue;
            }
            if (text.length()>(key.equals("备注")?2000:256)) throw ApiFault.invalid(key+"超出长度限制");
            String value=text.strip();
            if (key.endsWith("时间") || key.equals("出生年月")) value=date(value,key.equals("出生年月"));
            if (key.equals("年龄")) Inputs.integer(value,0,1,130);
            if (key.equals("身份证号码") && !value.matches("[0-9]{15}|[0-9]{17}[0-9Xx]"))
                throw ApiFault.invalid("请核对身份证号码，使用文本格式保存 15 或 18 位号码");
            values.put(key,value);
        }
        return Crypto.json(values);
    }

    /** 新增关联账号，发展名册首条培养记录与详细字段一并提交。 */
    private void create(Actor actor,String section,UUID id,Map<String,Object> input,UUID trace) {
        boolean members=section.equals("members");
        var employee=person(input,members);
        var fields=new LinkedHashMap<>(input);
        if(members) fillMissing(fields,employee);
        String values=validate(fields);
        String category=Objects.toString(input.get("身份"),"").strip();
        if (members) {
            if(db.count("SELECT count(*) FROM portal.party_profile WHERE user_id=?",employee.get("id"))>0)
                throw ApiFault.conflict("该员工已有发展档案，请在党员发展中办理转入或检查支部名册");
            if(db.update("INSERT INTO portal.party_member(id,user_id,fields,stage) VALUES(?,?,?::jsonb,?) ON CONFLICT DO NOTHING",
                    id,employee.get("id"),values,memberStage(category))==0) throw ApiFault.conflict("该员工已在支部党员名册中");
        } else {
            int index=LABELS.indexOf(category);
            if (index<0 || index>=4) throw ApiFault.invalid("身份应为入党申请人、入党积极分子、发展对象或预备党员");
            String day=Objects.toString(input.get("记录日期"),"").strip();
            String note=Objects.toString(input.get("培养记录"),"").strip();
            service.development(id,"",Sql.map("employeeNo",input.get("工号"),"stage",OfficeService.STAGES.get(index),
                    "recordedOn",day.isEmpty()?LocalDate.now(ZoneId.of("Asia/Shanghai")).toString():date(day,false),
                    "note",note.isEmpty()?"建立发展档案":note),actor.userId(),values);
        }
        audit.event(actor.userId(),"PLATFORM",OfficeArea.of(section).name(),id,"PARTY_RECORD_CREATE","SUCCEEDED",trace);
    }

    /** 不可改绑员工。支部身份独立维护，发展阶段通过培养记录变更。 */
    @PutMapping("/{id}")
    @Transactional
    public Object save(@PathVariable String section,@PathVariable UUID id,@RequestBody Map<String,Object> body,
                       HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        String table=table(actor,section);
        identity.lockActor(actor);
        UUID trace=ApiController.requestId(request);
        if (body.containsKey("version")) {
            var allowed=new ArrayList<>(COLUMNS);
            allowed.remove("姓名");
            boolean members=section.equals("members");
            if(!members) allowed.remove("身份");
            allowed.add("version");
            Inputs.only(body,allowed.toArray(String[]::new));
            int version=Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE);
            String values=validate(body);
            int changed;
            if(members){
                String stage=body.containsKey("身份")?memberStage(Inputs.text(body,"身份",16)):null;
                // 已任支委必须保留正式党员身份，调整名单后方可纠正。
                db.required("SELECT id FROM portal.party_member WHERE id=? FOR UPDATE",id);
                if("PROBATION".equals(stage) && db.count("SELECT count(*) FROM portal.party_officer WHERE member_id=?",id)>0)
                    throw ApiFault.conflict("该员工已担任支委，请先调整支委名单");
                changed=db.update("""
                    UPDATE portal.party_member SET fields=fields || ?::jsonb,stage=coalesce(?,stage),
                    details_version=details_version+1,updated_at=now() WHERE id=? AND details_version=?
                    """,values,stage,id,version);
            } else {
                // 先锁档案再核对是否已经转入，避免等待另一事务时使用旧快照。
                db.required("SELECT id FROM portal.party_profile WHERE id=? FOR UPDATE",id);
                changed=db.update("UPDATE "+table+" p SET fields=fields || ?::jsonb,details_version=details_version+1,updated_at=now() WHERE id=? AND details_version=?"+active(section),values,id,version);
            }
            if(changed!=1) throw ApiFault.conflict("资料已变更或已转入支部名册，请刷新后重试");
            audit.event(actor.userId(),"PLATFORM",OfficeArea.of(section).name(),id,"PARTY_RECORD_EDIT","SUCCEEDED",trace);
        } else {
            Inputs.only(body,columns(section).toArray(String[]::new));
            create(actor,section,id,body,trace);
        }
        return ApiController.envelope("OK","保存成功",Sql.map("id",id),trace);
    }

    /** 导入限制 4 MiB、1000 行。不覆盖旧记录，任一行失败全部回滚，仅报错行号和问题。 */
    @PostMapping("/import")
    @Transactional
    public Object upload(@PathVariable String section,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        table(actor,section);
        Inputs.only(body,"data");
        byte[] bytes;
        try { bytes=Base64.getDecoder().decode(Inputs.text(body,"data",5592408)); }
        catch (IllegalArgumentException bad) { throw ApiFault.invalid("请使用完整的 XLSX 模板"); }
        if (bytes.length>4194304) throw ApiFault.invalid("工作簿不能超过 4 MB");
        var rows=ImportWorkbook.readMeeting(bytes,"PARTY-2-"+section,headers(section));
        identity.lockActor(actor);
        UUID trace=ApiController.requestId(request);
        for (var row:rows) {
            try { create(actor,section,UUID.randomUUID(),row.values(),trace); }
            catch (ApiFault failure) {
                throw new ApiFault(failure.status,failure.code,"第 "+row.number()+" 行："+failure.getMessage()+"。本批未导入");
            }
        }
        return ApiController.envelope("OK","导入成功",Sql.map("count",rows.size()),trace);
    }
}
