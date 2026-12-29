package com.company.platform.production;

import com.company.platform.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.stereotype.Component;

import static com.company.platform.Inputs.*;

/** 产品工艺、批次岗位和实物交接。所有写操作由 Production 的同一事务和操作号保护。 */
@Component
public class ProductionWork {
    static final String REGISTER="PLATFORM.PRODUCTION_REGISTER";
    /** 登记、启用和建批预览共用同一资格口径。查看岗位可维护获指派的工艺，不能办理现场填报。 */
    static final String OWNER_ACCESS="""
        CASE WHEN u.status<>'ACTIVE' OR iam.system_administrator(u.id) OR NOT iam.action_enabled(u.id,'PLATFORM.PRODUCTION_VIEW') THEN 'NONE'
             WHEN iam.action_enabled(u.id,'PLATFORM.PRODUCTION_SUBMIT') THEN 'SUBMIT' ELSE 'VIEW' END
        """;
    private final Sql db;
    private final ProductionTemplates templates;
    ProductionWork(Sql db,ProductionTemplates templates){this.db=db;this.templates=templates;}

    /** 未登记的产品由登记岗先指定负责人。已有产品的负责人变更须由登记岗完成启用。 */
    boolean canEditProducts(Actor actor) {
        return !actor.systemAdministrator() && (actor.actions().contains(REGISTER) || db.one("""
            SELECT 1 FROM portal.production_product WHERE owner_id=?
            UNION ALL SELECT 1 FROM portal.production_product_draft WHERE owner_id=? AND product_id IS NULL
            LIMIT 1
            """,actor.userId(),actor.userId())!=null);
    }

    /** 仅返回本人可维护的草稿，避免把尚未生效的配置暴露给普通查看或建批岗位。 */
    List<Map<String,Object>> productDrafts(Actor actor) {
        if(actor.systemAdministrator())return List.of();
        return db.rows("""
            SELECT d.id,d.product_id,d.version,d.body::text AS body
            FROM portal.production_product_draft d LEFT JOIN portal.production_product p ON p.id=d.product_id
            WHERE ? OR (d.owner_id=? AND (p.id IS NULL OR p.owner_id=d.owner_id))
            ORDER BY d.updated_at DESC,d.id
            """,actor.actions().contains(REGISTER),actor.userId()).stream().map(row->{
                var item=Sql.view(row,"id,product_id,version");
                item.put("body",Crypto.JSON.readValue((String)row.get("body"),Map.class));
                return item;
            }).toList();
    }

    /** 锁定指定版本并按库中指派关系授权，不能凭请求里的负责人字段认领草稿。 */
    private UUID lockDraft(Actor actor,UUID draft,int version){
        var row=db.required("""
            SELECT d.product_id,d.owner_id,d.version,p.owner_id AS current_owner
            FROM portal.production_product_draft d LEFT JOIN portal.production_product p ON p.id=d.product_id
            WHERE d.id=? FOR UPDATE OF d
            """,draft);
        if(!actor.actions().contains(REGISTER) && (!actor.userId().equals(row.get("owner_id"))
            || row.get("product_id")!=null && !actor.userId().equals(row.get("current_owner")))) throw ApiFault.denied();
        if(!Objects.equals(row.get("version"),version))throw ApiFault.conflict("草稿已更新，请刷新后继续编辑");
        return (UUID)row.get("product_id");
    }

    /** 放弃指定版本的草稿，已启用的工艺和历史批次保持不变。 */
    UUID discardDraft(Actor actor,UUID draft,Map<String,Object> body){
        only(body,"draftVersion");
        lockDraft(actor,draft,integer(body.get("draftVersion"),0,1,Integer.MAX_VALUE));
        db.update("DELETE FROM portal.production_product_draft WHERE id=?",draft);
        return draft;
    }

    /** 产品登记和暂存共用的基本信息。version 属于已启用产品，draftId 只用于本次编辑。 */
    private record ProductChange(String name,String specification,String template,UUID owner,int version,
                                 List<Map<String,Object>> steps,Object workshop,UUID draftId) {}

    /** 两个入口都核验基础信息与归属，草稿可暂缺操作步骤，正式启用再校验工艺细节。 */
    private ProductChange productChange(Actor actor,UUID id,Map<String,Object> body,int draftVersion) {
        only(body,"name","specification","template","ownerId","steps","version","draftId","draftVersion");
        UUID draft=nullableUuid(body.get("draftId"));
        boolean register=actor.actions().contains(REGISTER);
        if(!register && id==null && draft==null)throw ApiFault.denied();
        if((draft==null)!=(draftVersion==0))throw ApiFault.invalid("请同时提供草稿标识和版本");
        if(draft!=null && !Objects.equals(lockDraft(actor,draft,draftVersion),id))
            throw ApiFault.invalid("草稿与当前产品不匹配");
        int version=integer(body.get("version"),0,0,Integer.MAX_VALUE);
        if(id!=null){
            var product=db.required("""
                SELECT p.owner_id,p.version,d.id AS draft_id FROM portal.production_product p
                LEFT JOIN portal.production_product_draft d ON d.product_id=p.id WHERE p.id=? FOR UPDATE OF p
                """,id);
            if(!register && !actor.userId().equals(product.get("owner_id")))throw ApiFault.denied();
            if(!Objects.equals(product.get("version"),version))throw ApiFault.conflict("产品已更新，请刷新后重试");
            if(!Objects.equals(product.get("draft_id"),draft))throw ApiFault.conflict("该产品已有草稿，请继续编辑或放弃草稿");
        }
        UUID owner=uuid(body.get("ownerId"));
        if(!register && !actor.userId().equals(owner))throw ApiFault.denied();
        var account=db.required("SELECT "+OWNER_ACCESS+" AS access FROM iam.user_account u WHERE u.id=?",owner);
        if("NONE".equals(account.get("access")))throw ApiFault.invalid("所选负责人无法维护生产工艺，请重新选择或核对人员权限");
        String name=text(body,"name",120),template=text(body,"template",40);
        var base=db.required("SELECT workshop FROM portal.production_route WHERE code=? AND template_code IS NULL",template);
        return new ProductChange(name,optional(body,"specification",120),template,owner,version,
            objects(body.getOrDefault("steps",List.of()),100),base.get("workshop"),draft);
    }

    /** 仅暂存配置，草稿版本从 1 递增，保留所基于的正式版本供启用时核对。 */
    UUID saveDraft(Actor actor,Map<String,Object> body,int draftVersion){
        var input=new LinkedHashMap<>(body);
        UUID product=nullableUuid(input.remove("productId"));
        var change=productChange(actor,product,input,draftVersion);
        validateDraftSteps(change.steps());
        String json=Crypto.json(Sql.map("name",change.name(),"specification",change.specification(),
            "template",change.template(),"ownerId",change.owner(),"steps",change.steps(),"version",change.version()));
        if(change.draftId()==null){
            UUID draft=UUID.randomUUID();
            if(db.update("""
                INSERT INTO portal.production_product_draft(id,product_id,owner_id,body) VALUES(?,?,?,?::jsonb)
                ON CONFLICT (product_id) DO NOTHING
                """,draft,product,change.owner(),json)!=1)throw ApiFault.conflict("该产品已有草稿，请刷新后继续编辑");
            return draft;
        }
        db.update("""
            UPDATE portal.production_product_draft SET owner_id=?,body=?::jsonb,version=version+1,updated_at=clock_timestamp()
            WHERE id=?
            """,change.owner(),json,change.draftId());
        return change.draftId();
    }

    /** 只检查编辑器恢复所需的数据结构。名称可以留空、步骤和表单可以未完成，业务规则在启用时校验。 */
    private static void validateDraftSteps(List<Map<String,Object>> steps){
        for(var step:steps){
            draftText(step,"displayNo","stepCode","name","parameters");
            if(!(step.get("equipmentIds") instanceof List<?> devices))throw ApiFault.invalid("请提供候选设备列表");
            for(var device:devices)uuid(device);
            for(var operation:objects(step.get("operations"),500))draftText(operation,"code","name","note");
            for(var form:objects(step.get("forms"),50)){
                draftText(form,"code","name");
                for(var item:objects(form.get("metrics"),200)){
                    draftText(item,"code","name","unit","mode","valueType","inputType","operationCode","project");
                    if(!(item.get("required") instanceof Boolean))throw ApiFault.invalid("请明确记录项是否必填");
                    ProductionTemplates.trend(item,"NUMBER".equals(item.get("valueType")),true);
                    // 草稿可暂存未填完的十进制文本，启用前统一校验范围。
                    for(String key:List.of("processTarget","processLow","processHigh"))optional(item,key,26);
                    // 未选起止时间时可暂存，引用目标是否有效在启用时核对。
                    for(String key:List.of("startRef","endRef")){
                        if(!item.containsKey(key))continue;
                        if(!"DURATION".equals(item.get("inputType")))throw ApiFault.invalid("仅自动时长可配置起止时间");
                        ProductionTemplates.timeRef(item.get(key));
                    }
                }
                for(var point:objects(form.get("testPoints"),50))draftText(point,"code","name");
            }
        }
    }

    /** 空文字仍可继续编辑，缺失字段或非文本值不能直接回填到表单。 */
    private static void draftText(Map<String,Object> row,String... fields){
        for(String field:fields)if(!(row.get(field) instanceof String))throw ApiFault.invalid("草稿格式不正确，缺少文本字段 "+field);
    }

    /** 仅替换车间生产段，公共交接和质量节点来自原模板。成功启用和清除对应草稿同事务完成。 */
    UUID saveProduct(Actor actor, UUID id, Map<String,Object> body) {
        var change=productChange(actor,id,body,integer(body.get("draftVersion"),0,1,Integer.MAX_VALUE));
        if(change.steps().isEmpty()) throw ApiFault.invalid("产品至少需要一道生产工序");
        UUID product=id==null?UUID.randomUUID():id;
        String revision="P"+UUID.randomUUID().toString().replace("-","");
        db.update("INSERT INTO portal.production_route(code,name,workshop,template_code) VALUES(?,?,?,?)",revision,change.name(),change.workshop(),change.template());
        int seq=0;
        boolean added=false;
        for(var node:db.rows("SELECT * FROM portal.production_node WHERE route_code=? ORDER BY seq",change.template())){
            if("prod".equals(node.get("stage"))){
                if(!added){
                    seq=templates.addSteps(id,change.steps(),revision,seq,node.get("location"),change.workshop());
                    added=true;
                }
            }else db.update("INSERT INTO portal.production_node(route_code,key,seq,name,location,stage,execution_site) VALUES(?,?,?,?,?,?,?)",
                revision,node.get("key"),++seq,node.get("name"),node.get("location"),node.get("stage"),"pack".equals(node.get("stage"))?"B15":node.get("execution_site"));
        }
        if(db.one("SELECT id FROM portal.production_product WHERE name=? AND id<>?",change.name(),product)!=null)
            throw ApiFault.conflict("已有同名产品");
        try{
            if(id==null)db.update("INSERT INTO portal.production_product(id,name,specification,route_code,owner_id,registered_by) VALUES(?,?,?,?,?,?)",
                product,change.name(),change.specification(),revision,change.owner(),actor.userId());
            else db.update("UPDATE portal.production_product SET name=?,specification=?,route_code=?,owner_id=?,version=version+1 WHERE id=?",
                change.name(),change.specification(),revision,change.owner(),id);
        }catch(org.springframework.dao.DuplicateKeyException duplicate){throw ApiFault.conflict("已有同名产品");}
        db.update("INSERT INTO portal.production_product_route(product_id,route_code) VALUES(?,?)",product,revision);
        if(change.draftId()!=null)db.update("DELETE FROM portal.production_product_draft WHERE id=?",change.draftId());
        return product;
    }

    /** 旧模板可能只有表单，新工艺可能只有操作说明。建批和岗位办理统一按这两种配置识别。 */
    private boolean structuredRoute(String route){
        return db.one("""
            SELECT 1 FROM portal.production_form WHERE route_code=?
            UNION ALL SELECT 1 FROM portal.production_operation WHERE route_code=? LIMIT 1
            """,route,route)!=null;
    }

    /** 批次使用不可变路线以及当时生效的生产负责人，后续产品修改只影响新批次。 */
    UUID createBatch(Actor actor,Map<String,Object> body,List<String> allowedShops) {
        only(body,"productId","productVersion","batchNo","quantity","unit","procedureNo","procedureVersion","recordNo","author","approver","reviewer","materials");
        var product=db.required("SELECT p.*,r.workshop FROM portal.production_product p JOIN portal.production_route r ON r.code=p.route_code WHERE p.id=? FOR SHARE OF p",uuid(body.get("productId")));
        if(allowedShops!=null && !allowedShops.contains(product.get("workshop")))throw ApiFault.denied();
        if(integer(body.get("productVersion"),0,1,Integer.MAX_VALUE)!=((Number)product.get("version")).intValue())throw ApiFault.conflict("产品工艺已调整，请重新选择产品");
        var materials=objects(body.get("materials"),200);
        if(materials.isEmpty())throw ApiFault.invalid("请填写本批所需物料");
        UUID id=UUID.randomUUID();
        int count=db.update("""
            INSERT INTO portal.production_batch(id,product_id,product_name,route_code,lead_id,node_key,batch_no,batch_quantity,batch_unit,
                procedure_no,procedure_version,record_no,author_name,approver_name,reviewer_name,picking_state,created_by,entry_mode,recipe_version)
            VALUES(?,?,?,?,?,'instruction',?,?,?,?,?,?,?,?,?,'DRAFT',?,?,?)
            ON CONFLICT DO NOTHING
            """,id,product.get("id"),product.get("name"),product.get("route_code"),product.get("owner_id"),text(body,"batchNo",120),
            quantity(body,"quantity"),text(body,"unit",24),text(body,"procedureNo",120),text(body,"procedureVersion",60),text(body,"recordNo",120),
            text(body,"author",100),text(body,"approver",100),text(body,"reviewer",100),actor.userId(),
            structuredRoute((String)product.get("route_code"))?"STRUCTURED":"LEGACY",product.get("version"));
        if(count==0)throw ApiFault.conflict("该产品已有这个批号");
        int seq=0;
        for(var material:materials){
            only(material,"name","unit","quantity");
            db.update("INSERT INTO portal.production_material(id,batch_id,seq,name,unit,planned) VALUES(?,?,?,?,?,?)",
                UUID.randomUUID(),id,++seq,text(material,"name",120),text(material,"unit",24),quantity(material,"quantity"));
        }
        db.update("INSERT INTO portal.production_duty(batch_id,node_key,person_id) SELECT ?,key,? FROM portal.production_node WHERE route_code=?",id,product.get("owner_id"),product.get("route_code"));
        return id;
    }

    /** 管理员配置账号权限，批次负责人在批内指定各节点的业务负责人。 */
    UUID assign(Actor actor,UUID id,Map<String,Object> body){
        only(body,"nodeKey","personId");
        var batch=locked(id);
        if(!actor.userId().equals(batch.get("lead_id")))throw ApiFault.denied();
        if(db.update("UPDATE portal.production_duty SET person_id=? WHERE batch_id=? AND node_key=?",person(body,"personId"),id,text(body,"nodeKey",40))!=1)
            throw ApiFault.invalid("这个节点不属于本批次");
        return id;
    }

    /** 每次收料的数量按物料累计。一次多人交接只登记一条流水，两个岗位共享同一交接时刻。 */
    UUID act(Actor actor,UUID id,Map<String,Object> body) {
        only(body,"kind","occurredAt","givers","receivers","documentNo","note","lines","evidenceId","acceptShort","signed","substitute","slipPicker");
        String kind=choice(body.get("kind"),"DISPATCH","RECEIVE","READY","HANDOVER","CHECK");
        String node=switch(kind){case "DISPATCH"->"instruction";case "CHECK"->"pick";default->"prepare";};
        var batch=locked(id);
        UUID owner=duty(id,node);
        if(!actor.userId().equals(owner) && !(kind.equals("HANDOVER") && actor.userId().equals(duty(id,"pick"))))throw ApiFault.denied();
        String state=(String)batch.get("picking_state");
        Set<String> allowed=switch(kind){
            case "DISPATCH"->Set.of("DRAFT");case "RECEIVE"->Set.of("SENT");case "READY"->Set.of("RECEIVED");
            case "HANDOVER"->Set.of("READY","PARTIAL");default->Boolean.TRUE.equals(body.get("acceptShort"))?Set.of("DELIVERED","PARTIAL"):Set.of("DELIVERED");};
        if(!allowed.contains(state))throw ApiFault.conflict("本批当前进度不能办理这一步，请刷新核对");
        if(kind.equals("CHECK"))requireProgress(id);
        if(kind.equals("CHECK") && state.equals("PARTIAL") && (optional(body,"note",1800).isBlank() || db.one("SELECT id FROM portal.production_issue WHERE batch_id=? AND node_key IN ('prepare','pick') AND decision='继续办理'",id)==null))
            throw ApiFault.conflict("剩余物料未交清。若确认短收结案，请先由负责人处理差异并填写本次核对说明");
        Timestamp at;
        try{at=Timestamp.from(Instant.parse(text(body,"occurredAt",40)));}catch(DateTimeParseException e){throw ApiFault.invalid("请填写实际办理时间");}
        if(db.one("SELECT id FROM portal.production_job_event WHERE batch_id=? AND occurred_at>? LIMIT 1",id,at)!=null)
            throw ApiFault.invalid("实际办理时间早于本批上一次交接");
        String givers=kind.equals("HANDOVER")?text(body,"givers",600):optional(body,"givers",600);
        String receivers=text(body,"receivers",600), number=optional(body,"documentNo",120), note=optional(body,"note",1800);
        if(kind.equals("CHECK") && !Boolean.TRUE.equals(body.get("signed")))throw ApiFault.invalid("请确认已按领料单逐项核对签字");
        if(kind.equals("HANDOVER")){
            String picker=(String)db.required("SELECT u.name FROM portal.production_duty d JOIN iam.user_account u ON u.id=d.person_id WHERE d.batch_id=? AND d.node_key='pick'",id).get("name");
            boolean originalPresent=Arrays.stream(receivers.split("[、,，;；\\n]")).map(String::trim).anyMatch(picker::equals);
            if((!originalPresent || Boolean.TRUE.equals(body.get("substitute"))) && note.isBlank())throw ApiFault.invalid("请填写代领人的姓名和代领说明");
            String listed=text(body,"slipPicker",300);
            note="指定领料负责人 "+picker+"，单据所列领料人 "+listed+(note.isBlank()?"":"。"+note);
        }
        UUID evidence=nullableUuid(body.get("evidenceId")),event=UUID.randomUUID();
        if(evidence!=null)db.required("SELECT id FROM portal.production_submission WHERE id=? AND batch_id=? AND node_key IN (?,?)",evidence,id,node,kind.equals("HANDOVER")?"pick":node);
        if(Set.of("DISPATCH","READY","CHECK").contains(kind)&&number.isEmpty()&&evidence==null)
            throw ApiFault.invalid("请登记已填写的单据编号，或选择本批节点的单据");
        db.update("""
            INSERT INTO portal.production_job_event(id,batch_id,kind,occurred_at,recorder_id,owner_id,givers,receivers,document_no,note,evidence_id)
            VALUES(?,?,?,?,?,?,?,?,?,?,?)
            """,event,id,kind,at,actor.userId(),owner,givers,receivers,number,note,evidence);
        String nextState=switch(kind){
            case "DISPATCH"->"SENT";case "RECEIVE"->"RECEIVED";case "READY"->"READY";
            case "HANDOVER"->deliver(id,event,body)?"DELIVERED":"PARTIAL";default->"CHECKED";};
        String current=switch(nextState){case "SENT","RECEIVED","READY"->"prepare";default->"pick";};
        db.update("UPDATE portal.production_batch SET picking_state=?,node_key=?,version=version+1,updated_at=clock_timestamp() WHERE id=?",nextState,current,id);
        if(!current.equals(batch.get("node_key")))Production.recordNodeEvent(db,actor,id);
        return event;
    }

    private boolean deliver(UUID id,UUID event,Map<String,Object> body){
        var lines=objects(body.get("lines"),200);
        if(lines.isEmpty())throw ApiFault.invalid("请填写本次实际交接的物料和数量");
        for(var row:lines){
            only(row,"materialId","lot","quantity");
            UUID mid=uuid(row.get("materialId"));
            BigDecimal amount=quantity(row,"quantity");
            var material=db.required("SELECT remaining FROM portal.production_material_balance WHERE batch_id=? AND id=?",id,mid);
            if(amount.compareTo((BigDecimal)material.get("remaining"))>0)throw ApiFault.conflict("本次领取数量超过该项待交数量");
            int updated=db.update("INSERT INTO portal.production_delivery(event_id,material_id,lot,quantity) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",event,mid,text(row,"lot",120),amount);
            if(updated==0)throw ApiFault.invalid("同次交接的相同物料和批号请合并为一行");
        }
        return db.one("SELECT id FROM portal.production_material_balance WHERE batch_id=? AND remaining>0 LIMIT 1",id)==null;
    }

    /** 领料异常在整个流程可见。已读和作出处理决定是两件独立的事。 */
    UUID issue(Actor actor,UUID id,Map<String,Object> body){
        only(body,"nodeKey","description");
        var batch=locked(id);
        String node=text(body,"nodeKey",40);
        if(!actor.userId().equals(duty(id,node)))throw ApiFault.denied();
        UUID issue=UUID.randomUUID();
        db.update("INSERT INTO portal.production_issue(id,batch_id,node_key,description,reported_by,assignee_id) VALUES(?,?,?,?,?,?)",
            issue,id,node,text(body,"description",1600),actor.userId(),batch.get("lead_id"));
        db.update("UPDATE portal.production_batch SET updated_at=clock_timestamp() WHERE id=?",id);
        return issue;
    }
    UUID decide(Actor actor,UUID id,Map<String,Object> body){
        only(body,"issueId","decision","resolution");
        var batch=locked(id);
        if(!actor.userId().equals(batch.get("lead_id")))throw ApiFault.denied();
        UUID issue=uuid(body.get("issueId"));
        if(db.update("""
            UPDATE portal.production_issue SET decision=?,resolution=?,decided_by=?,decided_at=clock_timestamp()
            WHERE id=? AND batch_id=? AND (decision IS NULL OR decision='暂停跟进')
            """,choice(body.get("decision"),"继续办理","暂停跟进"),text(body,"resolution",1600),actor.userId(),issue,id)!=1)
            throw ApiFault.conflict("该异常已处理或不属于本批次");
        db.update("INSERT INTO portal.production_issue_decision(id,issue_id,decision,resolution,decided_by) SELECT ?,id,decision,resolution,decided_by FROM portal.production_issue WHERE id=?",UUID.randomUUID(),issue);
        db.update("UPDATE portal.production_batch SET updated_at=clock_timestamp() WHERE id=?",id);
        return issue;
    }

    /** 已明确暂停的批次仍可补证、登记现场实收；结束领料或进入后一工序前由负责人解除暂停。 */
    void requireProgress(UUID id){
        if(db.one("SELECT id FROM portal.production_issue WHERE batch_id=? AND decision='暂停跟进' LIMIT 1",id)!=null)
            throw ApiFault.conflict("批次负责人已登记暂停，请在异常待办中登记处理结果后再推进");
    }
    /** 锁定整批后再核对累计量，避免两次交接同时扣同一份余量。 */
    private Map<String,Object> locked(UUID id){
        var batch=db.required("SELECT * FROM portal.production_batch WHERE id=? AND product_id IS NOT NULL FOR UPDATE",id);
        // 新模板仍使用原岗位分工、领料签字和异常处理，不能借此推进生产节点。
        if(!"ONLINE".equals(batch.get("data_origin")) || ("STRUCTURED".equals(batch.get("entry_mode"))
            && !structuredRoute((String)batch.get("route_code"))))
            throw ApiFault.conflict("此批次不支持在线岗位办理");
        return batch;
    }
    /** 车间代录要同时具备岗位、独立建批及已启用的 ENTRY 范围。 */
    boolean entry(Actor actor,String site){
        return actor.actions().contains(Production.SUBMIT) && actor.actions().contains(Production.CREATE)
            && db.one("SELECT 1 FROM portal.production_recorder_scope WHERE user_id=? AND purpose='ENTRY' AND workshop=? AND enabled",actor.userId(),site)!=null;
    }
    UUID duty(UUID id,String node){
        return (UUID)db.required("SELECT person_id FROM portal.production_duty WHERE batch_id=? AND node_key=?",id,node).get("person_id");
    }
    private UUID person(Map<String,Object> body,String field){
        UUID id=uuid(body.get(field));
        db.required("SELECT id FROM iam.user_account WHERE id=? AND status='ACTIVE'",id);
        return id;
    }
    private static BigDecimal quantity(Map<String,Object> body,String field){
        String value=Objects.toString(body.get(field),"").trim();
        if(!value.matches("[0-9]{1,15}(\\.[0-9]{1,8})?"))throw ApiFault.invalid("数量最多15位整数、8位小数");
        BigDecimal n=new BigDecimal(value);
        if(n.signum()<=0)throw ApiFault.invalid("数量须大于零");
        return n;
    }
    static String optional(Map<String,Object> body,String key,int max){
        return body.get(key)==null||"".equals(body.get(key))?"":text(body,key,max);
    }

    /** 看板只取汇总，照片、签字和交接人员另在批次岗位记录中读取。 */
    void enrich(List<Map<String,Object>> batches,UUID onlyBatch) {
        var byId=new HashMap<Object,Map<String,Object>>();
        for(var b:batches){byId.put(b.get("id"),b);b.put("materials",new ArrayList<>());b.put("openIssues",new ArrayList<>());}
        String where=onlyBatch==null?"":" WHERE batch_id=?";
        Object[] args=onlyBatch==null?new Object[0]:new Object[]{onlyBatch};
        for(var m:db.rows("SELECT * FROM portal.production_material_balance"+where+" ORDER BY batch_id,seq",args))
            add(byId,m,"materials","id,name,unit,planned,received,remaining");
        for(var i:db.rows("SELECT i.*,u.name AS assignee FROM portal.production_issue i JOIN iam.user_account u ON u.id=i.assignee_id WHERE (decision IS NULL OR decision='暂停跟进')"+
                (onlyBatch==null?"":" AND batch_id=?")+" ORDER BY created_at DESC",args))
            add(byId,i,"openIssues","id,node_key,description,assignee,created_at,decision");
    }
    @SuppressWarnings("unchecked")
    private void add(Map<Object,Map<String,Object>> batches,Map<String,Object> row,String field,String fields){
        var batch=batches.get(row.get("batch_id"));
        if(batch!=null)((List<Object>)batch.get(field)).add(Sql.view(row,fields));
    }
    /** 建批车间的指令、备料、分次交接和核对记录，保留原始经办人与登记人。 */
    List<Map<String,Object>> jobEvents(UUID id){
        return views("""
            SELECT e.*,u.name AS recorder,o.name AS owner,
             (SELECT string_agg(m.name||' '||d.quantity||m.unit||'（'||d.lot||'）','、' ORDER BY m.seq,d.lot)
              FROM portal.production_delivery d JOIN portal.production_material m ON m.id=d.material_id WHERE d.event_id=e.id) AS materials
            FROM portal.production_job_event e JOIN iam.user_account u ON u.id=e.recorder_id JOIN iam.user_account o ON o.id=e.owner_id
            WHERE e.batch_id=? ORDER BY e.occurred_at,e.recorded_at
            """,id,"id,kind,occurred_at,recorded_at,recorder,owner,givers,receivers,document_no,evidence_id,note,materials");
    }
    /** 办理人查看本批的原始动作、交接明细、处理结果。 */
    void detail(Map<String,Object> b,UUID id){
        enrich(List.of(b),id);
        b.put("duties",views("SELECT d.node_key,d.person_id,u.name FROM portal.production_duty d JOIN iam.user_account u ON u.id=d.person_id WHERE batch_id=?",id,"node_key,person_id,name"));
        b.put("jobEvents",jobEvents(id));
        b.put("decisions",decisions(id));
        b.put("issues",issues(id));
    }
    /** 保留同一异常暂停跟进、继续办理等多次处理的先后顺序。 */
    List<Map<String,Object>> decisions(UUID id){
        return views("""
            SELECT d.*,u.name AS decider FROM portal.production_issue_decision d JOIN portal.production_issue i ON i.id=d.issue_id
            JOIN iam.user_account u ON u.id=d.decided_by WHERE i.batch_id=? ORDER BY d.decided_at
            """,id,"issue_id,decision,resolution,decider,decided_at");
    }
    /** 现场主动上报的异常独立于管理规则触发的预警。 */
    List<Map<String,Object>> issues(UUID id){
        return views("""
            SELECT i.*,u.name AS assignee,p.name AS reporter,z.name AS decider FROM portal.production_issue i
             JOIN iam.user_account u ON u.id=i.assignee_id JOIN iam.user_account p ON p.id=i.reported_by
             LEFT JOIN iam.user_account z ON z.id=i.decided_by WHERE batch_id=? ORDER BY i.created_at DESC
            """,id,"id,node_key,description,reporter,assignee,created_at,decision,resolution,decided_at,decider");
    }
    private List<Map<String,Object>> views(String sql,UUID id,String fields){
        return db.rows(sql,id).stream().map(row->Sql.view(row,fields)).toList();
    }
}
