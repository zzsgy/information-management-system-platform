package com.company.platform.community;

import com.company.platform.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/** 社区独立投票。规则、实际选票及审核共享主帖标识，所有写入以会话账号为准。 */
@Service
public class CommunityPolls {
    private final Sql db;
    private final IdentityService identity;
    private final CommunityText moderation;
    public CommunityPolls(Sql db, IdentityService identity, CommunityText moderation) {
        this.db=db; this.identity=identity; this.moderation=moderation;
    }

    /** 创建实名投票；开放征集可只写主题，固定模式须至少提供两个选项。相同操作号可重试。 */
    @Transactional
    public Map<String,Object> create(Actor actor, UUID operation, Map<String,Object> body) {
        boolean sheet=body.containsKey("questions");
        if(sheet) Inputs.only(body,"title","body","formKind","questions","frequency","visibility","startsAt","closesAt");
        else Inputs.only(body,"title","body","options","allowOptions","maxChoices","closesAt");
        identity.lockActor(actor);
        String digest=Crypto.hash(Crypto.json(Sql.map("poll",body)));
        var prior=db.one("SELECT id,request_digest FROM portal.community_content WHERE author_id=? AND operation_id=?",actor.userId(),operation);
        if(prior!=null) {
            if(!digest.equals(prior.get("request_digest"))) throw ApiFault.conflict("操作号已用于其他内容");
            return Sql.view(prior,"id");
        }
        String title=CommunityText.text(body.get("title"),120,"投票主题");
        String description=Objects.equals(body.getOrDefault("body",""),"") ? title : CommunityText.text(body.get("body"),3000,"说明");
        // 新问卷复用主帖身份、重试及审核流程，不向旧单选表写入任何候选项。
        var fields=new ArrayList<>(List.of(title,description));
        Map<String,Object> definition=sheet?PollSheet.prepare(body,fields):null;
        if(sheet) SheetOptions.validateInitial(db,definition);
        if(!sheet && !(body.get("allowOptions") instanceof Boolean)) throw ApiFault.invalid("请选择选项来源");
        boolean open=Boolean.TRUE.equals(body.get("allowOptions"));
        int limit=Inputs.integer(body.get("maxChoices"),1,1,20);
        if(!(body.getOrDefault("options",List.of()) instanceof List<?> raw) || raw.size()>50 || (!sheet && !open && raw.size()<2))
            throw ApiFault.invalid("固定投票至少需要两项，最多五十项");
        var labels=raw.stream().map(s->CommunityText.text(s,80,"选项")).toList();
        if(labels.stream().map(CommunityPolls::key).distinct().count()!=labels.size() || (!sheet && !open && limit>labels.size()))
            throw ApiFault.invalid("请检查重复选项及每人可选项数");
        fields.addAll(labels); moderation.requireAllowed(fields);
        Timestamp end=null;
        if(body.get("closesAt")!=null) {
            try { end=Timestamp.from(Instant.parse(body.get("closesAt").toString())); }
            catch(RuntimeException e) {throw ApiFault.invalid("截止时间格式无效");}
            if(!end.toInstant().isAfter(Instant.now())) throw ApiFault.invalid("截止时间必须在将来");
        }
        Timestamp start=null;
        if(body.get("startsAt")!=null) {
            try {start=Timestamp.from(Instant.parse(body.get("startsAt").toString()));}
            catch(RuntimeException e) {throw ApiFault.invalid("开始时间格式无效");}
            if(end!=null&&!start.before(end)) throw ApiFault.invalid("开始时间须早于截止时间");
        }
        UUID id=UUID.randomUUID();
        db.update("""
                INSERT INTO portal.community_content(id,kind,channel,author_id,anonymous,display_name,title,body,status,operation_id,request_digest)
                SELECT ?,'POLL','TEA',id,false,name,?,?,'PUBLISHED',?,? FROM iam.user_account WHERE id=?
                """,id,title,description,operation,digest,actor.userId());
        db.update("INSERT INTO portal.community_poll(post_id,allow_options,max_choices,closes_at,starts_at,sheet) VALUES(?,?,?,?,?,?::jsonb)",
                id,open,limit,end,start,definition==null?null:Crypto.json(definition));
        for(int i=0;i<labels.size();i++) insertOption(id,labels.get(i),i+1);
        return Sql.map("id",id);
    }

    /** 同一投票内按全半角及大小写识别重复名称，保留原文展示。 */
    static String key(String label) {
        return java.text.Normalizer.normalize(label,java.text.Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
    private void insertOption(UUID post,String label,int position) {
        db.update("INSERT INTO portal.community_option(id,post_id,label,position) VALUES(?,?,?,?)",UUID.randomUUID(),post,label,position);
    }

    /** 与管理下架共用主帖锁，串行处理最后一票、参与人补选项及重复提交。 */
    private Map<String,Object> lockPoll(Actor actor, UUID post) {
        identity.lockActor(actor);
        return db.required("""
                SELECT r.allow_options,r.max_choices,r.closes_at FROM portal.community_content c
                JOIN portal.community_poll r ON r.post_id=c.id WHERE c.id=? AND c.status='PUBLISHED' AND r.sheet IS NULL FOR UPDATE OF c
                """,post);
    }
    private static void requireOpen(Map<String,Object> rule) {
        if(rule.get("closes_at") instanceof String end && !Instant.parse(end).isAfter(Instant.now())) throw ApiFault.conflict("投票已截止");
    }

    /** 添加本人建议的选项，不代替投票；同一名称重试不增加计数。 */
    @Transactional
    public Map<String,Object> suggest(Actor actor,UUID post,Map<String,Object> body) {
        Inputs.only(body,"label");
        var rule=lockPoll(actor,post);requireOpen(rule);
        if(!Boolean.TRUE.equals(rule.get("allow_options"))) throw ApiFault.conflict("本投票的选项由发起人设定");
        String label=CommunityText.text(body.get("label"),80,"选项");
        moderation.requireAllowed(List.of(label));
        var existing=db.rows("SELECT label FROM portal.community_option WHERE post_id=?",post);
        if(existing.stream().noneMatch(row->key(row.get("label").toString()).equals(key(label)))) {
            if(existing.size()>=50) throw ApiFault.conflict("选项已满五十项");
            insertOption(post,label,existing.size()+1);
            db.update("UPDATE portal.community_content SET row_version=row_version+1 WHERE id=?",post);
        }
        return Sql.map("id",post);
    }

    /** 一次性提交整张单选或多选票；重复相同选票可重试，公开结果不含账号。 */
    @Transactional
    public Map<String,Object> ballot(Actor actor,UUID post,List<?> raw) {
        var rule=lockPoll(actor,post);
        if(raw.isEmpty() || raw.size()>(int)rule.get("max_choices")) throw ApiFault.invalid("所选项数超出投票范围");
        Set<UUID> selected=new HashSet<>();
        for(Object value:raw) if(!selected.add(Inputs.uuid(value))) throw ApiFault.invalid("选项重复");
        var prior=db.rows("SELECT option_id FROM portal.community_vote WHERE post_id=? AND user_id=?",post,actor.userId());
        if(!prior.isEmpty()) {
            if(prior.size()!=selected.size() || !prior.stream().allMatch(row->selected.contains(row.get("option_id"))))
                throw ApiFault.conflict("你已经投过票了");
        } else {
            requireOpen(rule);
            var available=db.rows("SELECT id FROM portal.community_option WHERE post_id=?",post);
            if(!available.stream().map(r->r.get("id")).toList().containsAll(selected)) throw ApiFault.invalid("选项不属于此投票");
            for(UUID option:selected) db.update("INSERT INTO portal.community_vote(post_id,user_id,option_id) VALUES(?,?,?)",post,actor.userId(),option);
        }
        return Sql.map("id",post);
    }
}
