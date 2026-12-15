package com.company.platform.storage;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import java.util.*;

/** 随本部门文件上传保留相对目录。无独立建目录入口，不更改管理委托和个人授权。 */
@Service
public class DriveUploadFolders {
    private final Sql db;
    private final Audit audit;

    public DriveUploadFolders(Sql db,Audit audit) {this.db=db;this.audit=audit;}

    /** 接收前只检查已有路径。检测通过后，在发布事务里补齐缺少的层级，发布失败一并回滚。 */
    public UUID resolve(Actor actor,UUID root,String relativeFolder,boolean publishing,UUID request) {
        String[] names=relativeFolder.split("/");
        var parent=db.required("""
            SELECT d.department_id,d.zone,(SELECT count(*) FROM drive.active_path(d.id)) AS depth
            FROM drive.folder d WHERE d.id=? FOR SHARE
            """,root);
        Object department=parent.get("department_id");
        if(!"DEPARTMENT_INTERNAL".equals(parent.get("zone")) || !actor.user().get("departmentId").equals(department))
            throw ApiFault.denied();
        if(((Number)parent.get("depth")).intValue()+names.length>128) throw ApiFault.invalid("上传后的目录层级不能超过 128 层");
        UUID current=root;
        for(String name:names) {
            String key=DriveLifecycle.nameKey(name);
            var child=child(current,key,actor.userId());
            if(child==null) {
                if(!publishing) return current;
                UUID id=UUID.randomUUID();
                int inserted=db.update("""
                    INSERT INTO drive.folder(id,parent_id,zone,department_id,folder_level,name,name_key)
                    VALUES(?,?,'DEPARTMENT_INTERNAL',?,'CHILD',?,?) ON CONFLICT(parent_id,name_key) WHERE state='ACTIVE' DO NOTHING
                    """,id,current,department,name,key);
                if(inserted==1) {
                    audit.event(actor.userId(),"DRIVE","FOLDER",id,"CREATE_FOLDER","SUCCEEDED",request);
                    current=id;
                    continue;
                }
                // 同一文件夹的其他文件先完成发布，按现有目录重新核权。
                child=child(current,key,actor.userId());
            }
            if(child==null || !Boolean.TRUE.equals(child.get("allowed"))) throw ApiFault.denied();
            current=(UUID)child.get("id");
        }
        return current;
    }

    private Map<String,Object> child(UUID parent,String key,UUID user) {
        return db.one("""
            SELECT id,drive.can_folder(?,id,'UPLOAD') AND drive.can_folder(?,id,'VIEW') AS allowed
            FROM drive.folder WHERE parent_id=? AND name_key=? AND state='ACTIVE' FOR SHARE
            """,user,user,parent,key);
    }
}
