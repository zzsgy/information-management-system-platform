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
        return " AND p.removed_at IS NULL"+(section.equals("development") ? " AND p.member_id IS NULL" : "");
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
    private void create(Actor actor,String section,UUID id,Map<String,Object> input,Map<String,Object> employee,UUID trace) {
        boolean members=section.equals("members");
        var fields=new LinkedHashMap<>(input);
        if(members) fillMissing(fields,employee);
        String values=validate(fields);
        String category=Objects.toString(input.get("身份"),"").strip();
        if (members) {
            if(db.count("SELECT count(*) FROM portal.party_profile WHERE user_id=? AND removed_at IS NULL AND member_id IS NULL",employee.get("id"))>0)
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
        table(actor,section);
        identity.lockActor(actor);
        UUID trace=ApiController.requestId(request);
        if (body.containsKey("version")) {
            update(actor,section,id,body,trace);
        } else {
            Inputs.only(body,columns(section).toArray(String[]::new));
            create(actor,section,id,body,person(body,section.equals("members")),trace);
        }
        return ApiController.envelope("OK","保存成功",Sql.map("id",id),trace);
    }

    /** 编辑和导入共用版本保护、支委任职检查与字段校验。 */
    private void update(Actor actor,String section,UUID id,Map<String,Object> body,UUID trace) {
        String table=table(actor,section);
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
            db.required("SELECT id FROM portal.party_member WHERE id=? AND removed_at IS NULL FOR UPDATE",id);
            if("PROBATION".equals(stage) && db.count("SELECT count(*) FROM portal.party_officer WHERE member_id=?",id)>0)
                throw ApiFault.conflict("该员工已担任支委，请先调整支委名单");
            changed=db.update("""
                UPDATE portal.party_member SET fields=fields || ?::jsonb,stage=coalesce(?,stage),
                details_version=details_version+1,updated_at=now() WHERE id=? AND details_version=?
                """,values,stage,id,version);
        } else {
            // 先锁档案再核对是否已经转入，避免等待另一事务时使用旧快照。
            db.required("SELECT id FROM portal.party_profile WHERE id=? AND removed_at IS NULL FOR UPDATE",id);
            changed=db.update("UPDATE "+table+" p SET fields=fields || ?::jsonb,details_version=details_version+1,updated_at=now() WHERE id=? AND details_version=?"+active(section),values,id,version);
        }
        if(changed!=1) throw ApiFault.conflict("资料已变更或已转入支部名册，请刷新后重试");
        audit.event(actor.userId(),"PLATFORM",OfficeArea.of(section).name(),id,"PARTY_RECORD_EDIT","SUCCEEDED",trace);
    }

    /** 仅本名册管理者可移除。核对资料及培养版本，支委、已转入或已变化的记录拒绝移除。 */
    @PutMapping("/{id}/remove")
    @Transactional
    public Object remove(@PathVariable String section,@PathVariable UUID id,@RequestBody Map<String,Object> body,
                         HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        String table=table(actor,section);
        identity.lockActor(actor);
        Inputs.only(body,"detailsVersion","version");
        boolean members=section.equals("members");
        // 与支委任命的共享锁互斥，先锁当前记录再核对任职和版本。
        var row=db.required("SELECT p.details_version"+(members?"":",p.version")+" FROM "+table+
                " p WHERE p.id=?"+active(section)+" FOR UPDATE",id);
        if (!row.get("details_version").equals(Inputs.integer(body.get("detailsVersion"),0,1,Integer.MAX_VALUE))
                || !members && !row.get("version").equals(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)))
            throw ApiFault.conflict("名册已变化，请刷新后重新核对");
        if(members && db.count("SELECT count(*) FROM portal.party_officer WHERE member_id=?",id)>0)
            throw ApiFault.conflict("该员工已担任支委，请先解除任职");
        db.update("UPDATE "+table+" SET removed_at=now(),removed_by=?,updated_at=now() WHERE id=?",actor.userId(),id);
        UUID trace=ApiController.requestId(request);
        audit.event(actor.userId(),"PLATFORM",OfficeArea.of(section).name(),id,"PARTY_RECORD_REMOVE","SUCCEEDED",trace);
        return ApiController.envelope("OK","移除成功",Sql.map("id",id),trace);
    }

    /** 仅返回同名核对所需标识和版本，不泄露证件、联系方式或历史记录。发展表省略姓名时以工号核对。 */
    private List<Map<String,Object>> candidates(String section,String table,String name,String number) {
        String version=section.equals("members")?"0":"p.version";
        return db.rows("SELECT p.id,u.name,u.employee_no AS \"employeeNo\",p.details_version AS \"detailsVersion\","+
                version+" AS version FROM "+table+" p JOIN iam.user_account u ON u.id=p.user_id WHERE "+
                (name.isEmpty()?"u.employee_no=?":"u.name=?")+active(section)+" ORDER BY u.employee_no",
                name.isEmpty()?number:name);
    }

    /** 暂存通过核对的行；同一员工只能出现一次，全部核对完毕才会执行写入。 */
    private record Plan(int line, Map<String,Object> fields, Map<String,Object> employee, Map<String,Object> match) {}

    /** 根据原 Excel 行号解析决定；同一人必须仍是同一条记录、同一版本，不同人需重新核实完整工号。 */
    private Plan resolve(ImportWorkbook.Row row,String section,String table,Map<String,Object> choice,
                         List<Map<String,Object>> pending) {
        var input=new LinkedHashMap<>(row.values());
        // 工作簿解析器只返回非空单元格，不能把空白转换成编辑表单的清空指令。
        boolean members=section.equals("members");
        String name=Objects.toString(input.get("姓名"),"").strip();
        String number=Objects.toString(input.get("工号"),"").strip();
        if (members && name.isEmpty()) throw ApiFault.invalid("姓名必填");
        if (name.isEmpty() && number.isEmpty()) throw ApiFault.invalid("请填写工号");
        if (name.length()>128 || number.length()>64) throw ApiFault.invalid("姓名或工号过长");
        var matches=candidates(section,table,name,number);
        // 同名员工均未入册时，也允许在核对页直接补工号。
        boolean needNumber=choice==null && matches.isEmpty() && number.isEmpty() && (!members || db.count(
                "SELECT count(*) FROM iam.user_account WHERE status='ACTIVE' AND NOT it_shared_account AND name=?",name)>1);
        Map<String,Object> match=null;
        if (choice==null && (!matches.isEmpty() || needNumber)) {
            var fields=input.keySet().stream().filter(k->!k.equals("工号") && !k.equals("姓名")).toList();
            pending.add(Sql.map("row",row.number(),"name",name.isEmpty()?matches.getFirst().get("name"):name,
                    "number",number,"candidates",matches,"fields",fields));
            return null;
        }
        if (choice!=null) {
            if (choice.containsKey("id")) {
                Inputs.only(choice,"row","id","detailsVersion","version");
                UUID id=Inputs.uuid(choice.get("id"));
                match=matches.stream().filter(m->m.get("id").equals(id)).findFirst()
                        .orElseThrow(()->ApiFault.conflict("原记录已变化，请重新上传核对"));
                if(!match.get("detailsVersion").equals(Inputs.integer(choice.get("detailsVersion"),0,1,Integer.MAX_VALUE))
                        || !match.get("version").equals(Inputs.integer(choice.get("version"),-1,0,Integer.MAX_VALUE)))
                    throw ApiFault.conflict("原记录已变化，请重新上传核对");
                if (!number.isEmpty() && !number.equals(match.get("employeeNo")))
                    throw ApiFault.invalid("表中工号与所选人员不符，请核对");
                input.put("工号",match.get("employeeNo"));
            } else {
                Inputs.only(choice,"row","employeeNo");
                String other=Inputs.text(choice,"employeeNo",64);
                // 发展表仅填了原工号时，以弹窗展示的候选姓名复核补充的另一个工号。
                if(name.isEmpty() && !number.equals(other)) {
                    if(matches.isEmpty()) throw ApiFault.conflict("原记录已变化，请重新上传核对");
                    input.put("姓名",matches.getFirst().get("name"));
                }
                if(matches.stream().anyMatch(m->other.equals(m.get("employeeNo"))))
                    throw ApiFault.invalid("该工号已在册，请确认同一人或填写另一工号");
                input.put("工号",other);
            }
        }
        var employee=person(input,members);
        // 员工账号锁定后再用不可变的账号标识核对，防止核对期间工号调整导致错写。
        if(match!=null && db.count("SELECT count(*) FROM "+table+" p WHERE p.id=? AND p.user_id=?"+active(section),
                match.get("id"),employee.get("id"))!=1)
            throw ApiFault.conflict("人员关联已变化，请重新上传核对");
        return new Plan(row.number(),input,employee,match);
    }

    /** 空白不送入更正流程。培养阶段变化或新记录沿用原顺序、日期校验及预备党员转入事务。 */
    private void merge(Actor actor,String section,Plan plan,UUID trace) {
        var fields=new LinkedHashMap<>(plan.fields());
        var match=plan.match();
        UUID id=(UUID)match.get("id");
        fields.remove("工号");
        fields.remove("姓名");
        String note=Objects.toString(fields.remove("培养记录"),"");
        String day=Objects.toString(fields.remove("记录日期"),"");
        String label=section.equals("development")?Objects.toString(fields.remove("身份"),""):"";
        fields.put("version",match.get("detailsVersion"));
        update(actor,section,id,fields,trace);
        if (section.equals("members")) return;
        // update 已持有档案锁，在锁内复查培养版本，避免核对过程中被他人推进。
        var current=db.required("""
                SELECT p.version,r.stage FROM portal.party_profile p JOIN portal.party_record r
                ON r.profile_id=p.id AND r.version=p.version WHERE p.id=?
                """,id);
        if(!current.get("version").equals(match.get("version"))) throw ApiFault.conflict("培养记录已变化，请重新核对");
        String stage=(String)current.get("stage");
        if(!label.isEmpty()) {
            int index=LABELS.indexOf(label);
            if(index<0 || index>=4) throw ApiFault.invalid("请填写有效的发展身份");
            stage=OfficeService.STAGES.get(index);
        }
        if(!stage.equals(current.get("stage")) || !note.isEmpty() || !day.isEmpty())
            service.development(id,"records",Sql.map("version",match.get("version"),"stage",stage,
                    "recordedOn",day.isEmpty()?LocalDate.now(ZoneId.of("Asia/Shanghai")).toString():date(day,false),
                    "note",note.isEmpty()?"批量导入更新培养记录":note),actor.userId(),"{}");
    }

    /** 仅名册管理者可导入 4 MiB、1000 行以内的模板。未完成同名核对时返回待确认项，任一行失败整批回滚。 */
    @PostMapping("/import")
    @Transactional
    public Object upload(@PathVariable String section,@RequestBody Map<String,Object> body,HttpServletRequest request) {
        Actor actor=OfficeWorkController.actor(request);
        String table=table(actor,section);
        Inputs.only(body,"data","decisions");
        byte[] bytes;
        try { bytes=Base64.getDecoder().decode(Inputs.text(body,"data",5592408)); }
        catch (IllegalArgumentException bad) { throw ApiFault.invalid("请使用完整的 XLSX 模板"); }
        if (bytes.length>4194304) throw ApiFault.invalid("工作簿不能超过 4 MB");
        var rows=ImportWorkbook.readMeeting(bytes,"PARTY-2-"+section,headers(section));
        identity.lockActor(actor);
        UUID trace=ApiController.requestId(request);
        // 同一行只能有一条确认，未经过服务端员工与版本核对的决定不直接使用。
        var choices=new HashMap<Integer,Map<String,Object>>();
        for (var item:Inputs.objects(body.getOrDefault("decisions",List.of()),1000)) {
            int line=Inputs.integer(item.get("row"),0,3,1002);
            if(choices.put(line,item)!=null) throw ApiFault.invalid("同一行不能重复确认");
        }
        var pending=new ArrayList<Map<String,Object>>();
        var plans=new ArrayList<Plan>();
        var seen=new HashSet<Object>();
        int line=0,updated=0;
        try {
            for (var row:rows) {
                line=row.number();
                var plan=resolve(row,section,table,choices.remove(line),pending);
                if(plan==null) continue;
                if(!seen.add(plan.employee().get("id"))) throw ApiFault.invalid("同一员工在工作簿内重复，请合并资料");
                plans.add(plan);
            }
            if(!choices.isEmpty()) throw ApiFault.invalid("核对行与模板不符，请重新上传");
            if(!pending.isEmpty())
                return ApiController.envelope("OK","请先核对人员",Sql.map("count",0,"matches",pending),trace);
            for (Plan plan:plans) {
                line=plan.line();
                if(plan.match()==null) create(actor,section,UUID.randomUUID(),plan.fields(),plan.employee(),trace);
                else { merge(actor,section,plan,trace); updated++; }
            }
        } catch (ApiFault failure) {
            throw new ApiFault(failure.status,failure.code,"第 "+line+" 行："+failure.getMessage()+"。本批未导入");
        }
        return ApiController.envelope("OK","导入成功",Sql.map("count",rows.size(),"updated",updated),trace);
    }
}
