package com.company.platform.production;

import com.company.platform.*;
import com.company.platform.storage.StorageDomainPolicy;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 分片、合并和检测共用同一批次授权；原件下载另按已提交单据核验。 */
@Component
public class ProductionFiles implements StorageDomainPolicy {
    private final Sql db;
    public ProductionFiles(Sql db){this.db=db;}
    public boolean supports(String module,String purpose){
        return module.equals("PLATFORM")&&(purpose.equals("PRODUCTION_RECORD")||purpose.equals("PRODUCTION_HISTORY"));
    }
    public void require(Actor actor,String module,String purpose,UUID context,String action){
        actor.require(Production.VIEW);
        if(purpose.equals("PRODUCTION_HISTORY")){
            actor.require(ProductionHistory.IMPORT);
            db.required("""
                SELECT p.product_id FROM portal.production_product_route p JOIN portal.production_route r ON r.code=p.route_code
                JOIN portal.production_recorder_scope s ON s.workshop=r.workshop AND s.purpose='IMPORT' AND s.enabled
                WHERE p.product_id=? AND s.user_id=?
                """,context,actor.userId());
            return;
        }
        // 跟进附件以事项为上传上下文。收件人不因此获得整批原始单据的访问权。
        if(!actor.systemAdministrator() && db.one("""
            SELECT 1 FROM portal.production_follow_member m JOIN portal.production_follow f ON f.id=m.follow_id
            WHERE f.id=? AND f.state<>'DONE' AND m.user_id=? AND m.duty IN ('OWNER','HELP') AND NOT m.submitted
            """,context,actor.userId())!=null)return;
        actor.require(Production.SUBMIT);
        db.required("""
            SELECT b.id FROM portal.production_batch b WHERE b.id=? AND b.data_origin='ONLINE' AND (
              b.product_id IS NULL OR EXISTS (SELECT 1 FROM portal.production_duty d WHERE d.batch_id=b.id AND d.person_id=?)
              OR (b.entry_mode='STRUCTURED' AND ? AND EXISTS (
                SELECT 1 FROM portal.production_node n JOIN portal.production_recorder_scope s ON s.workshop=n.execution_site
                WHERE n.route_code=b.route_code AND (n.stage='prod' OR n.key='qc') AND s.user_id=? AND s.purpose='ENTRY' AND s.enabled)))
            """,context,actor.userId(),actor.actions().contains(Production.CREATE),actor.userId());
    }
}
