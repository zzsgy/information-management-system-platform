package com.company.platform.production;

import com.company.platform.*;
import com.company.platform.storage.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 生产台账与人工报警。业务单据保留提交事实，批次进度由有管理权的岗位登记。 */
@Service
public class Production {
    public static final String VIEW="PLATFORM.PRODUCTION_VIEW", SUBMIT="PLATFORM.PRODUCTION_SUBMIT";
    /** 独立建批不授予人工设备报警和其他岗位原单查阅能力。 */
    static final String CREATE="PLATFORM.PRODUCTION_CREATE";
    private static final String MANAGE="PLATFORM.PRODUCTION_BATCH", EQUIPMENT="PLATFORM.PRODUCTION_EQUIPMENT";
    private final Sql db;
    private final ProductionWork work;
    private final ProductionRecords records;
    private final ProductionMonitoring monitoring;
    private final ProductionSupervision supervision;
    private final ProductionTrace trace;
    private final ProductionPapers papers;
    private final ProductionQuality quality;
    private final ProductionDelivery delivery;
    private final ProductionHistory history;
    private final IdentityService identity;
    private final Audit audit;
    private final StorageFiles files;
    private final StorageBoundaries protection;

    public Production(Sql db,IdentityService identity,Audit audit,StorageFiles files,StorageBoundaries protection,ProductionWork work,ProductionRecords records,ProductionMonitoring monitoring,
                      ProductionPapers papers,ProductionQuality quality,ProductionDelivery delivery,ProductionHistory history,ProductionSupervision supervision,
                      ProductionTrace trace) {
        this.trace=trace;
        this.supervision=supervision;
        this.history=history;
        this.papers=papers; this.quality=quality; this.delivery=delivery;
        this.monitoring=monitoring;
        this.records=records;
        this.work=work;
        this.db=db; this.identity=identity; this.audit=audit; this.files=files; this.protection=protection;
    }
    private static final String BATCH_SQL="""
        SELECT b.*,b.route_code AS execution_route,coalesce(r.template_code,r.code) AS route_code,r.workshop,u.name AS current_owner,n.name AS node_name,n.location,n.stage FROM portal.production_batch b
        JOIN portal.production_route r ON r.code=b.route_code
        JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=b.node_key
        LEFT JOIN portal.production_duty duty ON duty.batch_id=b.id AND duty.node_key=b.node_key
        LEFT JOIN iam.user_account u ON u.id=duty.person_id
        """;
    private static final String BATCH_FIELDS="id,workshop,route_code,product_name,batch_no,node_key,node_name,location,stage,equipment,version,created_at,updated_at,product_id,execution_route,picking_state,lead_id,current_owner,qc_result,qc_document_no,qc_submission_id,is_sample,entry_mode,data_origin";
    private static final String ALARM_SQL="""
        SELECT a.*,b.batch_no,b.product_name,(a.resolved_at IS NULL) AS active,
               (a.is_sample OR coalesce(b.is_sample,false)) AS sample_alarm FROM portal.production_alarm a
        LEFT JOIN portal.production_batch b ON b.id=a.batch_id
        """;
    private static final String ALARM_FIELDS="id,batch_id,workshop,batch_no,product_name,node_name,equipment,instrument,value,limit_value,unit,direction,active,occurred_at,resolved_at,sample_alarm";

    /** 设备管理人员和平台 IT 可查看停用项；其他有生产查看权的人员只获得启用设备供选择。 */
    @Transactional(readOnly=true)
    public Map<String,Object> equipment(Actor actor) {
        actor.require(VIEW);
        boolean fullLedger=actor.systemAdministrator() || actor.actions().contains(EQUIPMENT);
        var items = db.rows("""
            SELECT id,workshop,code,name,node_name,status,enabled,version
            FROM portal.production_equipment WHERE enabled OR ?
            ORDER BY workshop,lower(code)
            """, fullLedger);
        var points=new HashMap<Object,List<Map<String,Object>>>();
        if(fullLedger){
            for(var row:db.rows("SELECT equipment_id,tag,confirmed FROM portal.production_equipment_point ORDER BY tag"))
                points.computeIfAbsent(row.get("equipment_id"),k->new ArrayList<>()).add(Sql.view(row,"tag,confirmed"));
        }
        return Sql.map("items",items.stream().map(row->{
            var item=Sql.view(row,"id,workshop,code,name,node_name,status,enabled,version");
            if(fullLedger)item.put("points",points.getOrDefault(row.get("id"),List.of()));
            return item;
        }).toList());
    }

    /** 管理员新增或修改目录项；编号在设备所在车间唯一，修改必须携带列表中的版本。 */
    @Transactional
    public Map<String,Object> saveEquipment(Actor actor, UUID operation, UUID request, UUID id, Map<String,Object> body) {
        boolean create = id == null;
        return command(actor, operation, request, EQUIPMENT, create ? "PRODUCTION_EQUIPMENT_CREATE" : "PRODUCTION_EQUIPMENT_UPDATE", id, body, () -> {
            if (create) Inputs.only(body, "workshop","code","name","nodeName","status","enabled","points");
            else Inputs.only(body, "workshop","code","name","nodeName","status","enabled","points","version");
            String workshop = Inputs.choice(body.get("workshop"), "B33","B15");
            String code = Inputs.text(body, "code", 64);
            String name = Inputs.text(body, "name", 80);
            String node = Inputs.text(body, "nodeName", 120);
            String status = Inputs.choice(body.get("status"), "CONFIRMED","EXAMPLE");
            if (!(body.get("enabled") instanceof Boolean enabled)) throw ApiFault.invalid("请选择设备启用状态");
            UUID equipmentId = create ? UUID.randomUUID() : id;
            try {
                if (create) {
                    db.update("""
                        INSERT INTO portal.production_equipment(id,workshop,code,name,node_name,status,enabled)
                        VALUES(?,?,?,?,?,?,?)
                        """, equipmentId, workshop, code, name, node, status, enabled);
                } else {
                    int version = Inputs.integer(body.get("version"), 0, 1, Integer.MAX_VALUE);
                    if (version == 0) throw ApiFault.invalid("请提交设备版本号");
                    int changed = db.update("""
                        UPDATE portal.production_equipment SET workshop=?,code=?,name=?,node_name=?,status=?,enabled=?,version=version+1
                        WHERE id=? AND version=?
                        """, workshop, code, name, node, status, enabled, id, version);
                    if (changed == 0) {
                        db.required("SELECT id FROM portal.production_equipment WHERE id=?", id);
                        throw ApiFault.conflict("设备配置已变化，请刷新后重试");
                    }
                }
            } catch (DuplicateKeyException duplicate) {
                throw ApiFault.conflict("本车间已使用这个设备编号");
            }
            if (!create && db.one("""
                SELECT 1 FROM portal.production_node_equipment ne
                JOIN portal.production_route r ON r.code=ne.route_code WHERE ne.equipment_id=? AND r.workshop<>?
                """,equipmentId,workshop)!=null) throw ApiFault.conflict("该设备已用于其他车间的工艺版本，请保留原设备并另行登记");
            if(body.containsKey("points"))savePoints(equipmentId,Inputs.objects(body.get("points"),200));
            return equipmentId;
        });
    }

    /** 位号按设备和现场标签核对。保留既有主键，旧客户端省略清单时不改变对应关系。 */
    private void savePoints(UUID equipment,List<Map<String,Object>> points){
        var tags=new HashSet<String>();
        for(var point:points){
            Inputs.only(point,"tag","confirmed");
            String tag=Inputs.text(point,"tag",80);
            if(!tags.add(tag))throw ApiFault.invalid("同一设备的中控位号重复");
            if(!(point.get("confirmed") instanceof Boolean confirmed))throw ApiFault.invalid("请选择位号核对状态");
            db.update("""
                INSERT INTO portal.production_equipment_point(id,equipment_id,tag,confirmed) VALUES(?,?,?,?)
                ON CONFLICT(equipment_id,tag) DO UPDATE SET confirmed=EXCLUDED.confirmed
                """,UUID.randomUUID(),equipment,tag,confirmed);
        }
        for(var old:db.rows("SELECT id,tag FROM portal.production_equipment_point WHERE equipment_id=?",equipment)){
            if(tags.contains(old.get("tag")))continue;
            try{
                db.update("DELETE FROM portal.production_equipment_point WHERE id=?",old.get("id"));
            }catch(org.springframework.dao.DataIntegrityViolationException inUse){
                throw ApiFault.conflict("位号已被引用，不能删除或更名，可将其改为待核对");
            }
        }
    }

    /** 通用看板只读取在线生产摘要。旧设备台账和领导预警均有独立授权入口。 */
    @Transactional(readOnly=true)
    public Map<String,Object> overview(Actor actor) {
        actor.require(VIEW);
        var nodes=db.rows("SELECT route_code,key,name,location,stage,parameters FROM portal.production_node ORDER BY route_code,seq");
        var routes=db.rows("SELECT code,name,workshop,template_code AS template FROM portal.production_route ORDER BY workshop DESC,code DESC");
        var byRoute=new HashMap<Object,List<Map<String,Object>>>();
        for(var node:nodes)byRoute.computeIfAbsent(node.get("route_code"),k->new ArrayList<>()).add(Sql.view(node,"key,name,location,stage,parameters"));
        for(var route:routes)route.put("nodes",byRoute.getOrDefault(route.get("code"),List.of()));
        var batches=db.rows(BATCH_SQL+" WHERE b.data_origin='ONLINE' ORDER BY b.updated_at DESC,b.id").stream().map(b->Sql.view(b,BATCH_FIELDS)).toList();
        work.enrich(batches,null);
        var mine=new HashSet<>(db.rows("SELECT DISTINCT batch_id FROM portal.production_duty WHERE person_id=?",actor.userId()).stream().map(d->d.get("batch_id")).toList());
        for(var batch:batches)batch.put("myDuty",mine.contains(batch.get("id")));
        var createShops=actor.actions().contains(CREATE) ? workshops(actor,"ENTRY") : List.of();
        return Sql.map("canManage",actor.actions().contains(MANAGE),"canManageEquipment",actor.actions().contains(EQUIPMENT),
                "canRegister",actor.actions().contains(ProductionWork.REGISTER),"canEditProducts",work.canEditProducts(actor),
                "canSubmit",actor.actions().contains(SUBMIT),
            "routes",routes.stream().filter(r->r.get("template")==null).toList(),"versions",routes.stream().filter(r->r.get("template")!=null).toList(),"batches",batches,
            "createWorkshops",createShops);
    }

    /** 独立建批、领导查看等职责还需匹配本人启用的车间范围。 */
    private List<String> workshops(Actor actor,String purpose) {
        return db.rows("SELECT workshop FROM portal.production_recorder_scope WHERE user_id=? AND purpose=? AND enabled ORDER BY workshop",
            actor.userId(),purpose).stream().map(row -> (String)row.get("workshop")).toList();
    }

    /** 旧人工报警由批次管理岗位和平台 IT 查阅。批次查询保留全部历史，台账仅返回未恢复及最近七天恢复记录。 */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> equipmentAlarms(Actor actor,UUID batchId) {
        actor.require(VIEW);
        if(!actor.systemAdministrator())actor.require(MANAGE);
        var alarms=batchId==null
            ? db.rows(ALARM_SQL+" WHERE a.resolved_at IS NULL OR a.resolved_at >= now()-interval '7 days' ORDER BY active DESC,a.occurred_at DESC,a.id")
            : db.rows(ALARM_SQL+" WHERE a.batch_id=? ORDER BY a.occurred_at DESC,a.id",batchId);
        return alarms.stream().map(row->Sql.view(row,ALARM_FIELDS)).toList();
    }

    /** 默认只查待处理，已处理的历史由领导主动打开。 */
    @Transactional(readOnly=true)
    public Map<String,Object> board(Actor actor){return supervision.board(actor);}
    @Transactional(readOnly=true)
    public List<Map<String,Object>> recipients(Actor actor){return supervision.people(actor);}
    @Transactional(readOnly=true)
    public Map<String,Object> follow(Actor actor,UUID id){return supervision.follow(actor,id);}
    @Transactional
    public Map<String,Object> transfer(Actor actor,UUID op,UUID request,Map<String,Object> body){
        return command(actor,op,request,ProductionMonitoring.HANDLE,"PRODUCTION_TRANSFER",null,body,()->supervision.transfer(actor,body));
    }
    @Transactional
    public Map<String,Object> respond(Actor actor,UUID op,UUID request,UUID id,Map<String,Object> body){
        return command(actor,op,request,VIEW,"PRODUCTION_FOLLOW",id,body,()->supervision.act(actor,id,body));
    }
    @Transactional
    public Map<String,Object> setOwner(Actor actor,UUID op,UUID request,Map<String,Object> body){
        return command(actor,op,request,ProductionMonitoring.RULE,"PRODUCTION_SITE_OWNER",null,body,()->supervision.setOwner(actor,body));
    }
    @Transactional(readOnly=true)
    public Map<String,Object> timing(Actor actor,UUID id){return supervision.timing(actor,id);}
    @Transactional
    public Map<String,Object> schedule(Actor actor,UUID op,UUID request,UUID id,Map<String,Object> body){
        return command(actor,op,request,ProductionMonitoring.RULE,"PRODUCTION_PLAN",id,body,()->supervision.schedule(actor,id,body));
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> leaderAlerts(Actor actor){return monitoring.alerts(actor,false);}
    @Transactional(readOnly=true)
    public List<Map<String,Object>> leaderBatches(Actor actor){return monitoring.batches(actor);}
    @Transactional(readOnly=true)
    public List<Map<String,Object>> leaderRecords(Actor actor,List<UUID> ids){return monitoring.records(actor,ids);}
    /** 领导按总批号查看建批时的路线及授权范围内的原始记录，历史纸单仅供追溯。 */
    @Transactional(readOnly=true)
    public Map<String,Object> leaderTrace(Actor actor,UUID batchId){return trace.read(actor,batchId);}
    @Transactional(readOnly=true)
    public List<Map<String,Object>> leaderReferences(Actor actor,UUID batchId){return monitoring.references(actor,batchId);}
    /** 仅领导可查含判定依据的趋势。每批每个子项返回一行，没有读数也保留该批。 */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> leaderTrends(Actor actor,List<UUID> ids,int limit,LocalDate from,LocalDate to,UUID batchId,String source){
        return monitoring.leaderTrends(actor,ids,limit,from,to,batchId,source);
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> handledAlerts(Actor actor){return monitoring.alerts(actor,true);}
    @Transactional(readOnly=true)
    public Map<String,Object> leaderAlert(Actor actor,UUID id){return monitoring.alert(actor,id);}
    @Transactional(readOnly=true)
    public Map<String,Object> leaderRules(Actor actor){return monitoring.rules(actor);}
    @Transactional
    public Map<String,Object> saveRule(Actor actor,UUID op,UUID request,Map<String,Object> body){
        return command(actor,op,request,ProductionMonitoring.RULE,"PRODUCTION_RULE_SAVE",null,body,()->monitoring.saveRule(actor,body));
    }
    @Transactional
    public Map<String,Object> handleAlert(Actor actor,UUID op,UUID request,UUID id,Map<String,Object> body){
        return command(actor,op,request,ProductionMonitoring.HANDLE,"PRODUCTION_ALERT_ACTION",id,body,()->monitoring.handle(actor,id,body));
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> trends(Actor actor,UUID metric,UUID batch){return monitoring.trends(actor,metric,batch);}

    /** 经营大屏按批次标识联动当前筛选。仅限查看生产监控的账号，不返回单据、人员或异常原文。 */
    @Transactional(readOnly=true)
    public Map<String,Object> boardInsights(Actor actor) {
        actor.require(VIEW);
        // 先找全历史首次投产和入库，再取上海近 30 个自然日，避免把跨月在产批次的后续工序算作新投产。
        var days=db.rows("""
            WITH first_stage AS (
                SELECT e.batch_id,n.stage,(min(e.changed_at) AT TIME ZONE 'Asia/Shanghai')::date AS day
                FROM portal.production_node_event e
                JOIN portal.production_batch b ON b.id=e.batch_id
                JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=e.node_key
                WHERE b.data_origin='ONLINE' AND n.stage IN ('prod','stored')
                GROUP BY e.batch_id,n.stage
            )
            SELECT day,batch_id,bool_or(stage='prod') AS started,bool_or(stage='stored') AS stored
            FROM first_stage
            WHERE day BETWEEN (now() AT TIME ZONE 'Asia/Shanghai')::date-29 AND (now() AT TIME ZONE 'Asia/Shanghai')::date
            GROUP BY day,batch_id ORDER BY day,batch_id
            """).stream().map(r->Sql.view(r,"day,batch_id,started,stored")).toList();
        // 路线只可按序前进。设备更新也会记入工序历史，只取当前节点首次出现的时刻，缺失时留空。
        var entered=db.rows("""
            SELECT e.batch_id,min(e.changed_at) AS at
            FROM portal.production_batch b
            JOIN portal.production_node_event e ON e.batch_id=b.id AND e.node_key=b.node_key
            WHERE b.data_origin='ONLINE' AND b.node_key<>'stored' GROUP BY e.batch_id
            """).stream().map(r->Sql.view(r,"batch_id,at")).toList();
        return Sql.map("days",days,"events",boardEvents(),"entered",entered);
    }

    /** 通用动态仅统计在线批次的流程、物料和岗位异常，避免通过事件条数推断报警。 */
    private List<Map<String,Object>> boardEvents() {
        return db.rows("""
            WITH recent_nodes AS (
                SELECT e.id,e.batch_id,e.batch_version,e.node_key,e.changed_at,n.name
                FROM portal.production_node_event e
                JOIN portal.production_batch b ON b.id=e.batch_id
                JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=e.node_key
                -- 新批次的仓库签收和物料交接已有岗位事件，避免同一动作显示两次。
                WHERE b.data_origin='ONLINE' AND (b.product_id IS NULL OR e.node_key NOT IN ('prepare','pick'))
                ORDER BY e.changed_at DESC,e.id DESC LIMIT 30
            )
            SELECT * FROM (SELECT 'node:'||e.id AS id,e.batch_id,e.changed_at AS at,'node' AS kind,
                   CASE WHEN e.node_key=(SELECT prev.node_key FROM portal.production_node_event prev
                                         WHERE prev.batch_id=e.batch_id AND prev.batch_version<e.batch_version
                                         ORDER BY prev.batch_version DESC LIMIT 1)
                        THEN '更新设备记录 · ' ELSE '进入 · ' END||e.name AS label
            FROM recent_nodes e
            UNION ALL
            SELECT 'job:'||id,batch_id,occurred_at,'job',
                   CASE kind WHEN 'DISPATCH' THEN '生产指令已送达' WHEN 'RECEIVE' THEN '仓库已签收指令'
                             WHEN 'READY' THEN '备料完成' WHEN 'HANDOVER' THEN '登记物料交接'
                             WHEN 'CHECK' THEN '领料已核对签字' ELSE '岗位办理' END
            FROM portal.production_job_event
            UNION ALL
            SELECT 'issue:'||id,batch_id,created_at,'issue','上报生产异常' FROM portal.production_issue
            UNION ALL
            SELECT 'decision:'||d.id,i.batch_id,d.decided_at,'issue','异常处理 · '||d.decision
            FROM portal.production_issue_decision d JOIN portal.production_issue i ON i.id=d.issue_id
            ) events WHERE EXISTS (SELECT 1 FROM portal.production_batch b WHERE b.id=events.batch_id AND b.data_origin='ONLINE')
            ORDER BY at DESC,id DESC LIMIT 30
            """).stream().map(r->Sql.view(r,"id,batch_id,at,kind,label")).toList();
    }

    /** 本批原单仅投影本人或生产管理员可见的资料。 */
    @Transactional(readOnly=true)
    public Map<String,Object> detail(Actor actor,UUID id) {
        actor.require(VIEW);
        var batch=Sql.view(db.required(BATCH_SQL+" WHERE b.id=? AND b.data_origin='ONLINE'",id),BATCH_FIELDS+",recipe_version,batch_quantity,batch_unit,procedure_no,procedure_version,record_no,author_name,approver_name,reviewer_name");
        if(actor.actions().contains(SUBMIT)||canReadBatchFiles(actor))work.detail(batch,id);
        else work.enrich(List.of(batch),id);
        batch.put("history",db.rows("""
            SELECT e.node_key,n.name AS node_name,n.location,e.equipment,e.changed_at FROM portal.production_node_event e
            JOIN portal.production_batch b ON b.id=e.batch_id JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=e.node_key
            WHERE b.id=? ORDER BY e.batch_version DESC
            """,id).stream().map(e->Sql.view(e,"node_key,node_name,location,equipment,changed_at")).toList());
        var rows=db.rows("""
            SELECT s.id,s.node_key,n.name AS node_name,s.document_type,s.document_no,s.note,s.result,
                s.submitted_at,u.name AS submitted_by,o.id AS object_id,o.original_name
            FROM portal.production_submission s JOIN portal.production_batch b ON b.id=s.batch_id
            JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=s.node_key
            JOIN iam.user_account u ON u.id=s.submitted_by LEFT JOIN storage.object o ON o.id=s.object_id
            WHERE s.batch_id=? AND (s.submitted_by=? OR ? OR b.lead_id=? OR EXISTS (SELECT 1 FROM portal.production_duty d WHERE d.batch_id=b.id AND d.person_id=? AND (d.node_key=s.node_key OR d.node_key IN ('prepare','pick') AND s.node_key IN ('instruction','prepare','pick')))) ORDER BY s.submitted_at DESC,s.id
            """,id,actor.userId(),canReadBatchFiles(actor),actor.userId(),actor.userId());
        batch.put("submissions",rows.stream().map(s->{
            var view=Sql.view(s,"id,node_key,node_name,document_type,document_no,result,note,submitted_at,submitted_by");
            view.put("attachment",s.get("object_id")==null?null:Sql.map("id",s.get("object_id"),"name",s.get("original_name")));
            return view;
        }).toList());
        return batch;
    }
    /** 台账中的原件清单和原件读取共用范围，不授予上传资格。 */
    private boolean canReadBatchFiles(Actor actor){
        return actor.systemAdministrator() || actor.actions().contains(MANAGE);
    }

    /** 原岗位共用产品目录和经办人员选项，单独获指派的负责人仅额外查阅自己负责的产品。 */
    @Transactional(readOnly=true)
    public Map<String,Object> catalog(Actor actor){
        actor.require(VIEW);
        boolean register=actor.actions().contains(ProductionWork.REGISTER);
        boolean fullCatalog=actor.systemAdministrator()||actor.actions().contains(MANAGE)||register||actor.actions().contains(SUBMIT);
        if(!fullCatalog && !actor.actions().contains(CREATE) && !work.canEditProducts(actor))throw ApiFault.denied();
        var shops=!fullCatalog && actor.actions().contains(CREATE)?workshops(actor,"ENTRY"):List.of();
        var products=db.rows("""
            SELECT p.id,p.name,p.specification,p.route_code,p.owner_id,p.version,u.name AS owner,r.workshop,r.template_code,
            """+ProductionWork.OWNER_ACCESS+"""
                   AS owner_access,
                   (NOT ? AND (? OR (p.owner_id=? AND (d.id IS NULL OR d.owner_id=p.owner_id)))) AS can_edit
            FROM portal.production_product p JOIN portal.production_route r ON r.code=p.route_code JOIN iam.user_account u ON u.id=p.owner_id
            LEFT JOIN portal.production_product_draft d ON d.product_id=p.id ORDER BY p.name
            """,actor.systemAdministrator(),register,actor.userId()).stream()
            .filter(p->fullCatalog || shops.contains(p.get("workshop")) || actor.userId().equals(p.get("owner_id")))
            .map(p->Sql.view(p,"id,name,specification,route_code,owner_id,version,owner,workshop,template_code,can_edit,owner_access")).toList();
        if(!fullCatalog || actor.systemAdministrator())return Sql.map("products",products,"people",List.of());
        // 登记岗指派负责人时区分维护工艺和现场办理，不随指派自动授予填报权限。
        if(register)return Sql.map("products",products,"people",db.rows("""
            SELECT u.id,u.name,u.employee_no,
            """+ProductionWork.OWNER_ACCESS+"""
                   AS owner_access
            FROM iam.user_account u WHERE u.status='ACTIVE' ORDER BY u.name,u.employee_no
            """).stream().map(p->Sql.view(p,"id,name,employee_no,owner_access")).toList());
        return Sql.map("products",products,"people",db.rows("SELECT id,name,employee_no FROM iam.user_account WHERE status='ACTIVE' ORDER BY name,employee_no").stream().map(p->Sql.view(p,"id,name,employee_no")).toList());
    }

    /** 仅返回登记岗或当前负责人可继续编辑的草稿。 */
    @Transactional(readOnly=true)
    public List<Map<String,Object>> productDrafts(Actor actor){
        actor.require(VIEW);
        return work.productDrafts(actor);
    }

    /** 操作号重放时仍回传提交所对应的草稿版本，避免误用他人后来保存的版本。 */
    @Transactional
    public Map<String,Object> saveProductDraft(Actor actor,UUID op,UUID request,Map<String,Object> body){
        int version=Inputs.integer(body.get("draftVersion"),0,1,Integer.MAX_VALUE);
        var result=command(actor,op,request,VIEW,"PRODUCTION_DRAFT_SAVE",null,body,()->work.saveDraft(actor,body,version));
        result.put("version",version+1);
        return result;
    }

    /** 负责人或登记岗放弃草稿，版本过期时拒绝删除。 */
    @Transactional
    public Map<String,Object> discardProductDraft(Actor actor,UUID op,UUID request,UUID id,Map<String,Object> body){
        return command(actor,op,request,VIEW,"PRODUCTION_DRAFT_DISCARD",id,body,()->work.discardDraft(actor,id,body));
    }

    /** 登记岗或经指派的负责人启用产品，授权由业务层按原产品和草稿归属核对。 */
    @Transactional
    public Map<String,Object> product(Actor actor,UUID op,UUID request,UUID id,Map<String,Object> body){
        return command(actor,op,request,VIEW,"PRODUCTION_PRODUCT_SAVE",id,body,()->work.saveProduct(actor,id,body));
    }
    @Transactional
    public Map<String,Object> job(Actor actor,UUID op,UUID request,UUID id,String action,Map<String,Object> body){
        return command(actor,op,request,SUBMIT,"PRODUCTION_"+action,id,body,()->switch(action){
            case "ASSIGN"->work.assign(actor,id,body);case "MATERIAL"->work.act(actor,id,body);
            case "REPORT"->work.issue(actor,id,body);case "DECIDE"->work.decide(actor,id,body);
            default->throw ApiFault.invalid("不支持的岗位操作");
        });
    }
    /** 读数详情与普通进度分开查询，执行岗位及特殊更正授权在实际车间校验。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> recordBook(Actor actor,UUID batch){
        var book=records.book(actor,batch);
        book.put("quality",quality.view(actor,batch));
        book.put("delivery",delivery.view(actor,batch));
        return book;
    }

    /** 复用操作号、会话重验和业务审计。目标分别是批次、工序执行或读数。 */
    @Transactional
    public Map<String,Object> execution(Actor actor,UUID op,UUID request,UUID target,String action,Map<String,Object> body){
        String permission=switch(action){
            case "REVISE" -> VIEW;
            case "CORRECT_REQUEST","CORRECT_ROUND" -> ProductionRecords.CORRECT;
            default -> SUBMIT;
        };
        return command(actor,op,request,permission,"PRODUCTION_"+action,target,body,()->switch(action){
            case "REQUEST","CORRECT_REQUEST" -> quality.request(actor,target,body,action.equals("CORRECT_REQUEST"));
            case "ROUND","CORRECT_ROUND" -> quality.round(actor,target,body,action.equals("CORRECT_ROUND"));
            case "SEND","RECEIVE","ADVANCE" -> delivery.advance(actor,target,action,body);
            case "START" -> records.start(actor,target,body);
            case "RECORD" -> records.record(actor,target,op,body);
            case "REVISE" -> records.revise(actor,target,body);
            case "INTERRUPTION" -> records.interruption(actor,target,body);
            case "FINISH" -> records.finish(actor,target,body);
            default -> throw ApiFault.invalid("不支持的工序操作");
        });
    }

    /** 新流程和历史记录不能从旧节点、单据或文件入口改写。 */
    static void requireLegacy(Map<String,Object> batch) {
        if(!"LEGACY".equals(batch.get("entry_mode")) || !"ONLINE".equals(batch.get("data_origin")))
            throw ApiFault.conflict("该批次不支持旧流程操作，请使用对应的工序或历史记录入口");
    }

    /** 当前账号写入时重验授权；同一操作号的重试复用首个成功回执，失败回滚单据和审计。 */
    private Map<String,Object> command(Actor actor,UUID op,UUID request,String permission,String action,UUID target,Map<String,Object> body,Supplier<UUID> write) {
        identity.lockActor(actor);
        // 旧批次推进与全检确认先以 VIEW 查批次再按岗位分流，IT 在分流和幂等回放前即只读。
        if(actor.systemAdministrator())throw ApiFault.denied();
        actor.require(VIEW); actor.require(permission);
        String digest=Crypto.hash(Crypto.json(Sql.map("action",action,"target",target,"input",new TreeMap<>(body))));
        var prior=db.one("SELECT request_digest,result_id FROM portal.production_command WHERE actor_id=? AND operation_id=?",actor.userId(),op);
        if(prior!=null) {
            if(!digest.equals(prior.get("request_digest")))throw ApiFault.conflict("此操作号已用于其他内容");
            return Sql.map("id",prior.get("result_id"));
        }
        UUID id=write.get();
        db.update("INSERT INTO portal.production_command(actor_id,operation_id,request_digest,result_id) VALUES(?,?,?,?)",actor.userId(),op,digest,id);
        audit.event(actor.userId(),"PLATFORM","PRODUCTION",id,action,"SUCCEEDED",request);
        return Sql.map("id",id);
    }
    @Transactional
    public Map<String,Object> importHistory(Actor actor,UUID op,UUID request,String action,UUID id,Map<String,Object> body){
        var receipt=command(actor,op,request,ProductionHistory.IMPORT,"PRODUCTION_HISTORY_"+action,id,body,()->switch(action){
            case "PREVIEW","MANUAL" -> history.preview(actor,body,action.equals("MANUAL"));
            case "COMMIT" -> history.commit(actor,id);
            default -> throw ApiFault.invalid("不支持的历史资料操作");
        });
        return history.report(actor,(UUID)receipt.get("id"));
    }

    /** 原批次管理岗保留建批权。中控独立建批按产品的实际车间核对授权，同一产品的总批号不可重复。 */
    @Transactional
    public Map<String,Object> createBatch(Actor actor,UUID operation,UUID request,Map<String,Object> body) {
        boolean manager=actor.actions().contains(MANAGE);
        return command(actor,operation,request,manager ? MANAGE : CREATE,"PRODUCTION_BATCH_CREATE",null,body,()->{
            UUID id=work.createBatch(actor,body,manager ? null : workshops(actor,"ENTRY"));
            recordNodeEvent(db,actor,id);
            return id;
        });
    }
    /** 管理员登记当前设备或下一节点。QC结论、QA放行单和正式入库单独立核验。 */
    @Transactional
    public Map<String,Object> updateNode(Actor actor,UUID operation,UUID request,UUID id,Map<String,Object> body) {
        return command(actor,operation,request,VIEW,"PRODUCTION_NODE_UPDATE",id,body,()->{
            Inputs.only(body,"nodeKey","equipment","version");
            String key=Inputs.text(body,"nodeKey",40),equipment=optional(body,"equipment",160);
            var batch=db.required("SELECT b.entry_mode,b.data_origin,b.product_id,b.picking_state,b.version,b.node_key,b.route_code,b.qc_submission_id,n.seq FROM portal.production_batch b JOIN portal.production_node n ON n.route_code=b.route_code AND n.key=b.node_key WHERE b.id=? FOR UPDATE OF b",id);
            requireLegacy(batch);
            if(batch.get("product_id")==null)actor.require(MANAGE);
            else {
                actor.require(SUBMIT);
                if(!"CHECKED".equals(batch.get("picking_state")))throw ApiFault.conflict("请先完成领料交接并逐项签字核对");
                if(!actor.userId().equals(work.duty(id,key)))throw ApiFault.denied();
            }
            if(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)!=((Number)batch.get("version")).intValue())throw ApiFault.conflict("批次状态已变化，请刷新重试");
            var next=db.one("SELECT seq FROM portal.production_node WHERE route_code=? AND key=?",batch.get("route_code"),key);
            if(next==null)throw ApiFault.invalid("此节点不属于本批生产路线");
            int delta=((Number)next.get("seq")).intValue()-((Number)batch.get("seq")).intValue();
            if(delta==1 && batch.get("product_id")!=null)work.requireProgress(id);
            if(delta!=0 && delta!=1)throw ApiFault.conflict("请选择当前节点或紧接的下一节点");
            if(delta==1 && key.equals("release") && batch.get("qc_submission_id")==null)
                throw ApiFault.conflict("请先选定本批 QC 报告并确认全检结论");
            if(delta==1 && Set.of("release","stored").contains(key) && db.count("SELECT count(*) FROM portal.production_submission WHERE batch_id=? AND node_key=? AND document_no<>''",id,key)==0)
                throw ApiFault.conflict(key.equals("release")?"请先登记本批 QA 放行单号":"请先登记本批正式入库单号");
            db.update("UPDATE portal.production_batch SET node_key=?,equipment=?,version=version+1,updated_at=clock_timestamp() WHERE id=?",key,equipment,id);
            recordNodeEvent(db,actor,id);
            return id;
        });
    }
    /** 由管理员选定本批明确的一份报告，只更新可见的全检摘要，不代替放行动作。 */
    @Transactional
    public Map<String,Object> confirmQc(Actor actor,UUID operation,UUID request,UUID id,Map<String,Object> body) {
        return command(actor,operation,request,VIEW,"PRODUCTION_QC_CONFIRM",id,body,()->{
            Inputs.only(body,"submissionId","version");
            var batch=db.required("SELECT entry_mode,data_origin,version,node_key,product_id FROM portal.production_batch WHERE id=? FOR UPDATE",id);
            boolean structured="STRUCTURED".equals(batch.get("entry_mode")) && "ONLINE".equals(batch.get("data_origin"));
            if(!structured)requireLegacy(batch);
            if(batch.get("product_id")==null)actor.require(MANAGE);
            else {actor.require(SUBMIT);if(!actor.userId().equals(work.duty(id,"qc")))throw ApiFault.denied();}
            if(!"qc".equals(batch.get("node_key")))throw ApiFault.conflict("只能在成品全检节点确认全检结论");
            if(Inputs.integer(body.get("version"),0,1,Integer.MAX_VALUE)!=((Number)batch.get("version")).intValue())throw ApiFault.conflict("批次状态已变化，请刷新重试");
            UUID submission=Inputs.uuid(body.get("submissionId"));
            if(structured)db.required("""
                SELECT t.id FROM portal.production_test_round t JOIN portal.production_step_run r ON r.id=t.run_id
                WHERE t.submission_id=? AND t.batch_id=? AND r.node_key='qc' AND r.state='OPEN'
                """,submission,id);
            var evidence=db.required("SELECT document_no,result FROM portal.production_submission WHERE id=? AND batch_id=? AND node_key='qc'",submission,id);
            if(evidence.get("document_no").equals("")||evidence.get("result").equals(""))throw ApiFault.invalid("全检结论和报告单号均须填写");
            db.update("UPDATE portal.production_batch SET qc_submission_id=?,qc_result=?,qc_document_no=?,version=version+1,updated_at=clock_timestamp() WHERE id=?",submission,evidence.get("result"),evidence.get("document_no"),id);
            return id;
        });
    }
    /** 员工按路线节点追加单据；先提交材料也不会改变批次进度或形成质量决定。 */
    @Transactional
    public Map<String,Object> submit(Actor actor,UUID operation,UUID request,UUID id,Map<String,Object> body) {
        return command(actor,operation,request,SUBMIT,"PRODUCTION_RECORD_SUBMIT",id,body,()->{
            Inputs.only(body,"nodeKey","documentType","documentNo","result","note","uploadId");
            var batch=db.required("SELECT entry_mode,data_origin,route_code,product_id FROM portal.production_batch WHERE id=? FOR SHARE",id);
            requireLegacy(batch);
            String node=Inputs.text(body,"nodeKey",40),type=Inputs.text(body,"documentType",100),number=optional(body,"documentNo",120);
            String result=optional(body,"result",500),note=optional(body,"note",2000);
            if(batch.get("product_id")!=null && !actor.userId().equals(work.duty(id,node)))throw ApiFault.denied();
            if(db.one("SELECT key FROM portal.production_node WHERE route_code=? AND key=?",batch.get("route_code"),node)==null)throw ApiFault.invalid("此节点不属于本批生产路线");
            return papers.save(actor,id,node,type,number,result,note,Inputs.nullableUuid(body.get("uploadId")));
        });
    }
    /** 管理员按当时的工序/设备记录观测，不能唯一关联批次时仅记现场车间。 */
    @Transactional
    public Map<String,Object> recordAlarm(Actor actor,UUID operation,UUID request,Map<String,Object> body) {
        return command(actor,operation,request,MANAGE,"PRODUCTION_ALARM_RECORDED",null,body,()->{
            Inputs.only(body,"batchId","workshop","nodeName","equipment","instrument","value","limitValue","unit","direction");
            UUID batch=Inputs.nullableUuid(body.get("batchId")),id=UUID.randomUUID();
            String shop=Inputs.choice(body.get("workshop"),"B33","B15");
            if(batch!=null)requireLegacy(db.required("SELECT entry_mode,data_origin FROM portal.production_batch WHERE id=?",batch));
            String node=Inputs.text(body,"nodeName",120),equipment=Inputs.text(body,"equipment",160),instrument=Inputs.text(body,"instrument",80);
            BigDecimal value=decimal(body,"value"),limit=decimal(body,"limitValue");
            String unit=Inputs.text(body,"unit",40),direction=Inputs.choice(body.get("direction"),"HIGH","LOW");
            if(direction.equals("HIGH")?value.compareTo(limit)<=0:value.compareTo(limit)>=0)throw ApiFault.invalid("触发读数应超出所选的上限或下限");
            db.update("INSERT INTO portal.production_alarm(id,batch_id,workshop,node_name,equipment,instrument,value,limit_value,unit,direction,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?)",id,batch,shop,node,equipment,instrument,value,limit,unit,direction,actor.userId());
            return id;
        });
    }
    /** 单次恢复保存原有触发记录和恢复人；不同操作号重复登记提示冲突。 */
    @Transactional
    public Map<String,Object> resolve(Actor actor,UUID operation,UUID request,UUID id,Map<String,Object> body) {
        return command(actor,operation,request,MANAGE,"PRODUCTION_ALARM_RESOLVED",id,body,()->{
            Inputs.only(body);
            var alarm=db.required("SELECT resolved_at FROM portal.production_alarm WHERE id=? FOR UPDATE",id);
            if(alarm.get("resolved_at")!=null)throw ApiFault.conflict("此报警已登记恢复");
            db.update("UPDATE portal.production_alarm SET resolved_at=clock_timestamp(),resolved_by=? WHERE id=?",actor.userId(),id);
            return id;
        });
    }
    /** 客户端只拿到下载响应，不接触双份存储的物理路径。 */
    public record Attachment(String name,Path path) { }
    /** 文件下载重新核对批次、引用、本人或管理资格、完整性及平台保护状态。 */
    @Transactional
    public Attachment download(Actor actor,UUID batch,UUID object,UUID request) {
        actor.require(VIEW);
        var file=db.required("""
            SELECT o.storage_key,o.byte_size,o.sha256,o.original_name FROM portal.production_submission s
            JOIN storage.object o ON o.id=s.object_id WHERE s.batch_id=? AND s.object_id=? AND o.state='READY'
            AND (s.submitted_by=? OR ? OR EXISTS (SELECT 1 FROM portal.production_batch b WHERE b.id=s.batch_id AND b.lead_id=?)
                 OR EXISTS (SELECT 1 FROM portal.production_duty d WHERE d.batch_id=s.batch_id AND d.person_id=?
                    AND (d.node_key=s.node_key OR d.node_key IN ('prepare','pick') AND s.node_key IN ('instruction','prepare','pick'))))
            """,batch,object,actor.userId(),canReadBatchFiles(actor),actor.userId(),actor.userId());
        return verifiedFile(actor,object,request,file);
    }
    @Transactional
    public Attachment followFile(Actor actor,UUID id,UUID object,UUID request){
        supervision.access(actor,id,false);
        var file=db.required("""
            SELECT o.storage_key,o.byte_size,o.sha256,o.original_name FROM portal.production_follow_file a
            JOIN portal.production_follow_event e ON e.id=a.event_id JOIN storage.object o ON o.id=a.object_id
            WHERE e.follow_id=? AND o.id=? AND o.state='READY'
            """,id,object);
        return verifiedFile(actor,object,request,file);
    }
    private Attachment verifiedFile(Actor actor,UUID object,UUID request,Map<String,Object> file){
        protection.requireReadable("PLATFORM");
        Path path=files.get().verifiedPrimary((String)file.get("storage_key"),((Number)file.get("byte_size")).longValue(),(String)file.get("sha256"));
        audit.event(actor.userId(),"PLATFORM","PRODUCTION",object,"PRODUCTION_ATTACHMENT_DOWNLOAD","SUCCEEDED",request);
        return new Attachment((String)file.get("original_name"),path);
    }
    /** 与当前状态同事务留存逐次登记，哪次设备变化也能按登记版本查询。 */
    static void recordNodeEvent(Sql db,Actor actor,UUID batch) {
        db.update("INSERT INTO portal.production_node_event(id,batch_id,node_key,batch_version,equipment,recorded_by) SELECT ?,id,node_key,version,equipment,? FROM portal.production_batch WHERE id=?",UUID.randomUUID(),actor.userId(),batch);
    }
    private static String optional(Map<String,Object> body,String key,int max) {
        Object raw=body.get(key);
        if(raw==null || raw instanceof String text && text.isBlank())return "";
        return Inputs.text(body,key,max);
    }
    private static BigDecimal decimal(Map<String,Object> body,String key) {
        String s=Objects.toString(body.get(key),"");
        if(!s.matches("-?[0-9]{1,16}(\\.[0-9]{1,8})?"))throw ApiFault.invalid("读数和限值须为数字（最多16位整数、8位小数）");
        return new BigDecimal(s);
    }
}
