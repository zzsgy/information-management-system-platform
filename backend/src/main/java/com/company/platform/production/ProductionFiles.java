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
    public boolean supports(String module,String purpose){return module.equals("PLATFORM")&&purpose.equals("PRODUCTION_RECORD");}
    public void require(Actor actor,String module,String purpose,UUID batch,String action){
        actor.require(Production.VIEW);actor.require(Production.SUBMIT);
        Production.requireLegacy(db.required("""
            SELECT entry_mode,data_origin FROM portal.production_batch b WHERE b.id=? AND (b.product_id IS NULL OR EXISTS
              (SELECT 1 FROM portal.production_duty d WHERE d.batch_id=b.id AND d.person_id=?))
            """,batch,actor.userId()));
    }
}
