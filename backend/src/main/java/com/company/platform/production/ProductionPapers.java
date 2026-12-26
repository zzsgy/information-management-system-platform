package com.company.platform.production;

import com.company.platform.*;
import com.company.platform.storage.StorageBoundaries;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 旧单据与结构化检验共用原件核验。附件必须属于同一批、同一上传人并通过文件检测。 */
@Component
class ProductionPapers {
    private final Sql db;
    private final StorageBoundaries protection;
    ProductionPapers(Sql db,StorageBoundaries protection){this.db=db;this.protection=protection;}

    UUID save(Actor actor,UUID id,String node,String type,String number,String result,String note,UUID upload){
        UUID object=null,entry=UUID.randomUUID();
        if(upload!=null) {
            protection.requireWritable("PLATFORM","PRODUCTION_RECORD");
            var source=db.required("""
                SELECT o.id FROM storage.upload_session s JOIN storage.object o ON o.id=s.object_id
                WHERE s.id=? AND s.uploader_id=? AND s.module='PLATFORM' AND s.purpose='PRODUCTION_RECORD'
                AND s.business_context_id=? AND s.state='COMPLETE' AND o.state='READY' AND o.check_result_ref IS NOT NULL
                """,upload,actor.userId(),id);
            object=(UUID)source.get("id");
        }
        if(number.isEmpty()&&result.isEmpty()&&note.isEmpty()&&object==null)throw ApiFault.invalid("请填写单号、结果、备注或附上文件");
        int bound=db.update("INSERT INTO portal.production_submission(id,batch_id,node_key,document_type,document_no,result,note,object_id,submitted_by) VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(object_id) DO NOTHING",entry,id,node,type,number,result,note,object,actor.userId());
        if(bound==0)throw ApiFault.conflict("此附件已经绑定到其他提交");
        if(object!=null)db.update("INSERT INTO storage.object_reference(id,object_id,owner_type,owner_id,reference_kind) VALUES(?,?,'PRODUCTION_RECORD',?,'BUSINESS')",UUID.randomUUID(),object,entry);
        return entry;
    }
}
