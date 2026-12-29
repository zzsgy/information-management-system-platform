package com.company.platform.production;

import com.company.platform.*;
import com.company.platform.storage.*;
import com.company.platform.production.ProductionWorkbook.Line;
import com.company.platform.production.ProductionHistoryBatch.Catalog;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import static com.company.platform.Inputs.*;

/** 历史资料按产品所属车间授权。原件在上传检测后绑定任务，确认时从同一对象重新读取。 */
@Component
public class ProductionHistory {
    static final String IMPORT="PLATFORM.PRODUCTION_IMPORT";
    private final Sql db;
    private final StorageFiles files;
    private final StorageBoundaries protection;
    public ProductionHistory(Sql db,StorageFiles files,StorageBoundaries protection){
        this.db=db;this.files=files;this.protection=protection;
    }

    /** 旧版本沿用路线中的名称和车间。只有当前路线可使用产品当前版号。 */
    private static final String ROUTES="""
        SELECT p.id AS product_id,r.name,r.workshop,r.code AS route_code,
            CASE WHEN p.route_code=r.code THEN p.version END AS version
        FROM portal.production_product_route v JOIN portal.production_product p ON p.id=v.product_id
        JOIN portal.production_route r ON r.code=v.route_code
        JOIN portal.production_recorder_scope s ON s.workshop=r.workshop AND s.purpose='IMPORT' AND s.enabled
        WHERE s.user_id=? AND EXISTS (SELECT 1 FROM portal.production_node n WHERE n.route_code=r.code AND n.step_code IS NOT NULL)
        """;
    public List<Map<String,Object>> versions(Actor actor){
        actor.require(Production.VIEW);actor.require(IMPORT);
        return db.rows(ROUTES+" ORDER BY r.workshop,r.name,version NULLS LAST,r.code",actor.userId()).stream()
            .map(r->Sql.view(r,"product_id,name,workshop,route_code,version")).toList();
    }
    private Map<String,Object> authorize(Actor actor,UUID product,String route){
        actor.require(Production.VIEW);actor.require(IMPORT);
        return db.required(ROUTES+" AND p.id=? AND r.code=?",actor.userId(),product,route);
    }
    /** 工序、表单、检验点编码只在所属层级内唯一。停用设备仍可对应旧纸单，未核对的位号不能使用。 */
    private Catalog catalog(String route){
        var steps=db.rows("""
            SELECT key,name,step_code,seq,execution_site FROM portal.production_node
            WHERE route_code=? AND step_code IS NOT NULL ORDER BY seq
            """,route);
        var metrics=db.rows("""
            SELECT n.step_code,n.name AS step_name,f.code AS form_code,f.name AS form_name,
                m.id AS metric_id,m.code AS metric_code,m.name,m.value_type,m.unit,m.mode,m.project,
                o.code AS operation_code,o.name AS operation_name,coalesce(m.input_type,m.value_type) AS input_type,
                m.duration_start_id,m.duration_end_id,af.code||' / '||a.code AS start_ref,bf.code||' / '||b.code AS end_ref,
                t.id AS point_id,t.code AS point_code,t.name AS point_name
            FROM portal.production_node n JOIN portal.production_form f ON f.route_code=n.route_code AND f.node_key=n.key
            JOIN portal.production_metric m ON m.form_id=f.id LEFT JOIN portal.production_test_point t ON t.form_id=f.id
            LEFT JOIN portal.production_operation o ON o.id=m.operation_id
            LEFT JOIN portal.production_metric a ON a.id=m.duration_start_id LEFT JOIN portal.production_form af ON af.id=a.form_id
            LEFT JOIN portal.production_metric b ON b.id=m.duration_end_id LEFT JOIN portal.production_form bf ON bf.id=b.form_id
            WHERE n.route_code=? ORDER BY n.seq,o.sort_order,f.sort_order,m.sort_order,t.code
            """,route);
        var devices=db.rows("""
            SELECT n.step_code,e.id,e.name,e.code,t.id AS point_id,t.tag
            FROM portal.production_node n JOIN portal.production_node_equipment a ON a.route_code=n.route_code AND a.node_key=n.key
            JOIN portal.production_equipment e ON e.id=a.equipment_id AND e.workshop=n.execution_site
            LEFT JOIN portal.production_equipment_point t ON t.equipment_id=e.id AND t.confirmed
            WHERE n.route_code=? ORDER BY n.seq,e.code,t.tag
            """,route);
        return new Catalog(steps,metrics,devices);
    }
    public Map<String,Object> fields(Actor actor,UUID product,String route){
        authorize(actor,product,route);
        var data=catalog(route);
        return Sql.map("headers",ProductionWorkbook.HEADERS,"metrics",data.metrics().stream()
            .map(r->Sql.view(r,"step_code,step_name,form_code,form_name,metric_code,name,value_type,unit,mode,point_code,point_name,"
                +"operation_code,operation_name,project,input_type,metric_id,duration_start_id,duration_end_id,start_ref,end_ref")).toList(),
            "devices",data.devices().stream().map(r->Sql.view(r,"step_code,code,name,tag")).toList());
    }
    public byte[] template(Actor actor,UUID product,String route){
        var version=authorize(actor,product,route);
        String name=version.get("name")+(version.get("version")==null?"":" · V"+version.get("version"));
        var data=catalog(route);
        var rows=new ArrayList<List<String>>();
        var columns=List.of("step_code","step_name","form_code","form_name","metric_code","name","input_type","unit","mode",
            "point_code","point_name","operation_code","operation_name","project","start_ref","end_ref");
        for(var m:data.metrics())rows.add(columns
            .stream().map(k->Objects.toString(m.get(k),"")).toList());
        rows.add(List.of("设备所属工序","设备编号","设备名称","已确认位号"));
        for(var d:data.devices())rows.add(List.of("step_code","code","name","tag").stream().map(k->Objects.toString(d.get(k),"")).toList());
        return ProductionWorkbook.template(product,route,name,rows);
    }

    UUID preview(Actor actor,Map<String,Object> body,boolean manual){
        only(body,"productId","routeCode",manual?"rows":"uploadId");
        UUID product=uuid(body.get("productId")),id=UUID.randomUUID(),object=null;
        String route=text(body,"routeCode",40);
        var version=authorize(actor,product,route);
        List<Line> lines;
        if(manual)lines=manual(body.get("rows"));
        else{
            protection.requireWritable("PLATFORM","PRODUCTION_HISTORY");
            var row=db.required("""
                SELECT s.object_id FROM storage.upload_session s WHERE s.id=? AND s.uploader_id=? AND s.module='PLATFORM'
                AND s.purpose='PRODUCTION_HISTORY' AND s.business_context_id=? AND s.state='COMPLETE'
                """,uuid(body.get("uploadId")),actor.userId(),product);
            object=(UUID)row.get("object_id");
            lines=workbook(object,product,route);
        }
        db.update("""
            INSERT INTO portal.production_import_job(id,source,object_id,route_code,actor_id,state) VALUES(?,?,?,?,?,'PREVIEW')
            """,id,manual?"MANUAL":"EXCEL",object,route,actor.userId());
        if(object!=null)db.update("""
            INSERT INTO storage.object_reference(id,object_id,owner_type,owner_id,reference_kind)
            VALUES(?,?,'PRODUCTION_HISTORY',?,'BUSINESS')
            """,UUID.randomUUID(),object,id);
        process(actor,id,version,lines,manual?"MANUAL":null);
        return id;
    }
    /** 手工行序与页面一致，批次表头独立编号。字段位置按同版本工作簿列定义解析。 */
    private List<Line> manual(Object raw){
        var lines=new ArrayList<Line>();
        for(var row:objects(raw,500)){
            only(row,"sheet","cells");
            int index=integer(row.get("sheet"),-1,0,2);
            if(index<0||!(row.get("cells") instanceof List<?> cells)
                ||(cells.size()!=ProductionWorkbook.HEADERS.get(index).size()&&cells.size()!=ProductionWorkbook.columns(index,true).size())
                ||cells.stream().anyMatch(v->!(v instanceof String)))throw ApiFault.invalid("请按模板字段填写补录行");
            lines.add(new Line(index,index==0?1:lines.size(),cells.stream().map(v->v.toString().strip()).toList(),null));
        }
        if(lines.isEmpty()||lines.stream().map(l->l.value("总批号")).distinct().count()!=1)
            throw ApiFault.invalid("每次手工补录一个总批号");
        return lines;
    }
    private List<Line> workbook(UUID object,UUID product,String route){
        protection.requireReadable("PLATFORM");
        var file=db.required("SELECT storage_key,byte_size,sha256 FROM storage.object WHERE id=? AND state='READY' AND check_result_ref IS NOT NULL",object);
        var path=files.get().verifiedPrimary((String)file.get("storage_key"),((Number)file.get("byte_size")).longValue(),(String)file.get("sha256"));
        return ProductionWorkbook.read(path,product,route);
    }
    /** 一个任务只含一个产品和版本。确认时锁任务，避免重复提交更改首次回执。 */
    private Map<String,Object> job(Actor actor,UUID id,boolean lock){
        actor.require(Production.VIEW);actor.require(IMPORT);
        return db.required("""
            SELECT j.id,j.object_id,j.source,j.state,j.created_at,j.route_code,i.product_id
            FROM portal.production_import_job j JOIN portal.production_import_batch i ON i.job_id=j.id
            WHERE j.id=? AND j.actor_id=? LIMIT 1
            """+(lock?" FOR UPDATE OF j":""),id,actor.userId());
    }
    UUID commit(Actor actor,UUID id){
        var row=job(actor,id,true);
        UUID product=(UUID)row.get("product_id");
        String route=(String)row.get("route_code");
        var version=authorize(actor,product,route);
        if(!"PREVIEW".equals(row.get("state")))return id;
        var lines=workbook((UUID)row.get("object_id"),product,route);
        process(actor,id,version,lines,"EXCEL");
        return id;
    }
    /** 预检与确认共用纸单校验。确认仅重查原先通过的批次，避免写入用户未确认的内容。 */
    private void process(Actor actor,UUID job,Map<String,Object> version,List<Line> lines,String source){
        UUID product=(UUID)version.get("product_id");
        String route=(String)version.get("route_code");
        var groups=lines.stream().collect(Collectors.groupingBy(l->l.value("总批号"),LinkedHashMap::new,Collectors.toList()));
        var catalog=catalog(route);
        int saved=0;
        for(var entry:groups.entrySet()){
            String no=entry.getKey();
            if("EXCEL".equals(source)&&db.one("""
                SELECT 1 FROM portal.production_import_batch WHERE job_id=? AND batch_no=? AND state='READY'
                """,job,no)==null)continue;
            boolean exists=db.one("SELECT 1 FROM portal.production_batch WHERE product_id=? AND batch_no=?",product,no)!=null;
            var batch=new ProductionHistoryBatch(entry.getValue(),catalog,exists);
            UUID batchId=null;
            if(source!=null&&batch.errors.isEmpty()){
                // 批次明细约束失败时回退到本批起点，其他批次和错误回执仍可提交。
                var tx=TransactionAspectSupport.currentTransactionStatus();
                Object mark=tx.createSavepoint();
                try{
                    batchId=batch.save(db,actor,version,source);
                    saved++;
                }catch(DataIntegrityViolationException conflict){
                    tx.rollbackToSavepoint(mark);
                    batch.errors.add(batch.first.issue("总批号","批次或记录发生冲突，本批未写入，请重新核对"));
                }finally{tx.releaseSavepoint(mark);}
            }
            db.update("""
                INSERT INTO portal.production_import_batch(job_id,product_id,batch_no,batch_id,state,errors,row_count)
                VALUES(?,?,?,?,?,?::jsonb,?) ON CONFLICT(job_id,product_id,batch_no)
                DO UPDATE SET batch_id=excluded.batch_id,state=excluded.state,errors=excluded.errors
                """,job,product,no,batchId,batchId!=null?"DONE":batch.errors.isEmpty()?"READY":"FAILED",
                Crypto.json(batch.errors),entry.getValue().size());
        }
        if(source!=null)db.update("UPDATE portal.production_import_job SET state=? WHERE id=?",saved==0?"FAILED":"FINISHED",job);
    }

    public Map<String,Object> report(Actor actor,UUID id){
        var row=job(actor,id,false);
        authorize(actor,(UUID)row.get("product_id"),(String)row.get("route_code"));
        var result=Sql.view(row,"id,source,state,created_at,product_id,route_code");
        result.put("items",db.rows("""
            SELECT batch_no,batch_id,state,row_count FROM portal.production_import_batch WHERE job_id=? ORDER BY batch_no
            """,id).stream().map(r->Sql.view(r,"batch_no,batch_id,state,row_count")).toList());
        result.put("errors",db.rows("""
            SELECT batch_no,e->>'sheet' AS sheet,e->>'row' AS row_number,e->>'column' AS field,e->>'original' AS original,e->>'reason' AS reason
            FROM portal.production_import_batch CROSS JOIN LATERAL jsonb_array_elements(errors) e WHERE job_id=? ORDER BY batch_no
            """,id).stream().map(r->Sql.view(r,"batch_no,sheet,row_number,field,original,reason")).toList());
        return result;
    }
    public List<Map<String,Object>> ledger(Actor actor,UUID product,String route,String search){
        authorize(actor,product,route);
        return db.rows("""
            SELECT b.id,b.batch_no,b.record_no,b.qc_document_no,b.qc_result,b.data_origin,b.history_date,b.created_at,u.name AS recorder
            FROM portal.production_batch b JOIN iam.user_account u ON u.id=b.created_by
            WHERE b.product_id=? AND b.route_code=? AND b.data_origin<>'ONLINE' AND strpos(b.batch_no,?)>0
            ORDER BY b.created_at DESC,b.batch_no LIMIT 100
            """,product,route,search.strip()).stream().map(r->Sql.view(r,"id,batch_no,record_no,qc_document_no,qc_result,data_origin,history_date,created_at,recorder")).toList();
    }
    public Map<String,Object> detail(Actor actor,UUID id){
        var row=db.required("SELECT product_id,route_code FROM portal.production_batch WHERE id=? AND data_origin<>'ONLINE'",id);
        authorize(actor,(UUID)row.get("product_id"),(String)row.get("route_code"));
        var readings=db.rows("""
            SELECT n.name AS step,s.equipment_snapshot,f.name AS form,o.name AS operation,m.name AS metric,m.project,
                coalesce(m.input_type,m.value_type) AS input_type,r.occurrence,r.point_tag,
                coalesce(r.numeric_value::text,r.text_value) AS value,r.unit,r.measured_at,r.round_id
            FROM portal.production_step_run s JOIN portal.production_node n ON n.route_code=s.route_code AND n.key=s.node_key
            JOIN portal.production_current_reading r ON r.run_id=s.id JOIN portal.production_metric m ON m.id=r.metric_id
            JOIN portal.production_form f ON f.id=m.form_id LEFT JOIN portal.production_operation o ON o.id=m.operation_id
            WHERE s.batch_id=? ORDER BY n.seq,o.sort_order,f.sort_order,m.sort_order,r.occurrence
            """,id).stream().map(r->Sql.view(r,"step,equipment_snapshot,form,operation,metric,project,input_type,occurrence,point_tag,value,unit,measured_at,round_id")).toList();
        var rounds=db.rows("""
            SELECT r.id,n.name AS step,p.name,q.seq,r.round_no,r.report_no,r.conclusion,r.finished_at
            FROM portal.production_test_round r JOIN portal.production_test_request q ON q.id=r.request_id
            JOIN portal.production_test_point p ON p.id=q.point_id JOIN portal.production_step_run s ON s.id=q.run_id
            JOIN portal.production_node n ON n.route_code=s.route_code AND n.key=s.node_key
            WHERE r.batch_id=? ORDER BY n.seq,p.code,q.seq,r.round_no
            """,id).stream().map(r->Sql.view(r,"id,step,name,seq,round_no,report_no,conclusion,finished_at")).toList();
        return Sql.map("readings",readings,"rounds",rounds);
    }
}
