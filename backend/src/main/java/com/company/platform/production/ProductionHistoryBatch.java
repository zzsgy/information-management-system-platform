package com.company.platform.production;

import com.company.platform.*;
import com.company.platform.production.ProductionWorkbook.Line;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** 同一纸质总批号内，工序只对应一台实际设备。请验与复检按原始序号分组。 */
final class ProductionHistoryBatch {
    record Catalog(List<Map<String,Object>> steps,List<Map<String,Object>> metrics,List<Map<String,Object>> devices) {}
    private record Run(UUID id,Map<String,Object> step,Map<String,Object> device){}
    private record Request(UUID run,UUID point,int seq){}
    private record Round(UUID request,int seq){}
    private record Result(UUID run,String document,String conclusion,Timestamp finished){}
    private record Key(UUID run,UUID metric,UUID round,int occurrence){}
    /** 时间节点的发生时刻与纸单的测量时间各自保存，行号用于定位跨行计算冲突。 */
    private record Reading(String mode,String unit,BigDecimal number,String text,Timestamp time,Object point,String tag,
                           Instant eventTime,Line line){}
    private final Map<String,Run> runs=new LinkedHashMap<>();
    private final Map<Request,UUID> requests=new LinkedHashMap<>();
    private final Map<Round,UUID> rounds=new LinkedHashMap<>();
    private final Map<UUID,Result> results=new LinkedHashMap<>();
    private final Map<Key,Reading> readings=new LinkedHashMap<>();
    final List<Map<String,Object>> errors=new ArrayList<>();
    final String no;
    final Line first;
    private Line header;
    private LocalDate historyDate;
    private String column;

    ProductionHistoryBatch(List<Line> lines,Catalog catalog,boolean exists){
        first=lines.getFirst();
        no=first.value("总批号");
        if(no.isBlank()||no.length()>120)errors.add(first.issue("总批号","请按文本填写 1 至 120 字的总批号"));
        if(exists)errors.add(first.issue("总批号","此产品已有该批次，不能覆盖或合并"));
        for(var line:lines){
            try{
                if(line.invalidField()!=null)fail(line.invalidField(),"单元格格式不符，请按模板格式填写，编号须为文本");
                for(String field:ProductionWorkbook.HEADERS.get(line.sheet()))
                    if(line.value(field).length()>1500)fail(field,"单元格内容超过 1500 字");
                switch(line.sheet()){
                    case 0 -> {
                        if(header!=null)fail("总批号","批次表重复登记");
                        header=line;
                        if(!line.value("生产日期").isBlank()){
                            try{historyDate=LocalDate.parse(line.value("生产日期"));}
                            catch(DateTimeException invalid){fail("生产日期","请按 yyyy-MM-dd 填写有效的生产日期，未知可留空");}
                        }
                    }
                    case 1 -> measurement(line,catalog);
                    case 2 -> quality(line,catalog);
                }
            }catch(ApiFault invalid){errors.add(line.issue(column,invalid.getMessage()));}
        }
        if(header==null)errors.add(first.issue("总批号","批次表缺少此总批号"));
        if(errors.isEmpty())calculateDurations(catalog);
    }
    private void fail(String field,String reason){
        column=field;
        throw ApiFault.invalid(reason);
    }
    private int sequence(Line line,String field){
        column=field;
        try{return Inputs.integer(line.value(field),0,1,Integer.MAX_VALUE);}
        catch(ApiFault invalid){throw ApiFault.invalid("请填写纸单上的正整数序号");}
    }
    private Timestamp time(Line line,String field){
        String value=line.value(field);
        if(value.isEmpty())return null;
        try{
            return Timestamp.from(LocalDateTime.parse(value.replace(' ','T')).atZone(ZoneId.of("Asia/Shanghai")).toInstant());
        }catch(DateTimeException failure){
            fail(field,"请填写有效的北京时间 yyyy-MM-dd HH:mm:ss，未知可留空");
            return null;
        }
    }
    /** 同工序的首行可能没有设备，后续纸单有依据时补齐设备，仍沿用同一个工序标识。 */
    private Run run(Line line,Catalog catalog,Map<String,Object> device){
        String code=line.value("工序编码");
        var prior=runs.get(code);
        if(prior!=null){
            if(device==null)return prior;
            if(prior.device()!=null&&!prior.device().get("id").equals(device.get("id")))fail("设备编号","同批同工序不能使用两台设备");
        }
        column="工序编码";
        var step=catalog.steps.stream().filter(s->code.equals(s.get("step_code"))).findFirst()
            .orElseThrow(()->ApiFault.invalid("当前工艺版本没有该工序"));
        var run=new Run(prior==null?UUID.randomUUID():prior.id,step,device);
        runs.put(code,run);
        return run;
    }
    private void measurement(Line line,Catalog catalog){
        String device=line.value("设备编号"),tag=line.value("中控位号");
        Map<String,Object> equipment=null;
        if(!device.isEmpty()){
            column="设备编号";
            var matches=catalog.devices.stream().filter(e->line.value("工序编码").equals(e.get("step_code"))&&device.equals(e.get("code"))).toList();
            if(matches.isEmpty())fail(column,"设备未关联此工序");
            equipment=matches.getFirst();
            if(!tag.isEmpty()){
                column="中控位号";
                equipment=matches.stream().filter(e->tag.equals(e.get("tag"))).findFirst()
                    .orElseThrow(()->ApiFault.invalid("位号与设备未确认对应"));
            }
        }else if(!tag.isEmpty())fail("设备编号","填写位号时必须同时填写对应设备");
        var run=run(line,catalog,equipment);
        var fields=fields(line,catalog);
        if(fields.getFirst().get("point_code")!=null)fail("表单编码","请验指标请填在质量结果表");
        reading(line,fields,run.id,null,tag.isEmpty()?null:equipment.get("point_id"),tag.isEmpty()?null:tag);
    }
    private List<Map<String,Object>> fields(Line line,Catalog catalog){
        var fields=catalog.metrics.stream().filter(m->line.value("工序编码").equals(m.get("step_code"))&&
            line.value("表单编码").equals(m.get("form_code"))).toList();
        if(fields.isEmpty())fail("表单编码","该工序下找不到此表单");
        return fields;
    }
    /** 多个指标可共享一张检验报告，报告字段必须在同一请验轮次内一致。 */
    private void quality(Line line,Catalog catalog){
        var run=run(line,catalog,null);
        var fields=fields(line,catalog);
        column="请验点";
        var point=fields.stream().filter(m->line.value("请验点").equals(m.get("point_code"))).findFirst()
            .orElseThrow(()->ApiFault.invalid("请验点不属于本表单"));
        var request=new Request(run.id,(UUID)point.get("point_id"),sequence(line,"请验序号"));
        var round=new Round(requests.computeIfAbsent(request,k->UUID.randomUUID()),sequence(line,"检验轮次"));
        UUID id=rounds.computeIfAbsent(round,k->UUID.randomUUID());
        var result=new Result(run.id,line.value("报告号"),line.value("检验结论"),time(line,"完成时间"));
        if(result.conclusion.isBlank())fail("检验结论","请填写纸质检验结论");
        var previous=results.putIfAbsent(id,result);
        if(previous!=null&&!previous.equals(result))fail("检验轮次","同轮次报告号、结论或完成时间不一致");
        if(line.value("指标编码").isEmpty()){
            if(previous!=null||line.cells().subList(10,14).stream().anyMatch(s->!s.isEmpty()))
                fail("指标编码","请补齐检验指标或删除重复表头");
            return;
        }
        reading(line,fields,run.id,id,null,null);
    }
    private void reading(Line line,List<Map<String,Object>> fields,UUID run,UUID round,Object point,String tag){
        column="指标编码";
        var metric=fields.stream().filter(m->line.value("指标编码").equals(m.get("metric_code"))).findFirst()
            .orElseThrow(()->ApiFault.invalid("指标不属于本表单"));
        if(round==null&&!line.value("步骤编码").isEmpty()&&!line.value("步骤编码").equals(metric.get("operation_code")))
            fail("步骤编码","该步骤与本工序、表单和指标的配置不符，请查阅编码对照");
        String mode=(String)metric.get("mode"),unit=(String)metric.get("unit");
        if(!line.value("单位").equals(Objects.toString(unit,"")))
            fail("单位","单位与指标定义不符，"+(unit==null||unit.isBlank()?"应留空":"应为 "+unit));
        int seq="ONCE".equals(mode)&&line.value("原始序号").isEmpty()?1:sequence(line,"原始序号");
        if("ONCE".equals(mode)&&seq!=1)fail("原始序号","单次指标只允许序号 1");
        String raw=line.value("实测值");
        if(raw.isEmpty())fail("实测值","缺少实测值，请移除没有原始记录的行，勿补零");
        column="实测值";
        BigDecimal number="NUMBER".equals(metric.get("value_type"))?ProductionRecords.number(raw):null;
        Instant at=null;
        if("DATETIME".equals(metric.get("input_type"))){
            raw=raw.replace(' ','T');
            at=ProductionRecords.operationTime(raw);
        }else if("DURATION".equals(metric.get("input_type"))&&number.signum()<0)fail(column,"历史耗时不能为负数");
        var value=new Reading(mode,unit,number,number==null?raw:null,time(line,"测量时间"),point,tag,at,line);
        var key=new Key(run,(UUID)metric.get("metric_id"),round,seq);
        if(readings.putIfAbsent(key,value)!=null)fail("原始序号","同批同一指标和序号重复");
    }

    /** 纸单可缺项且行序任意。仅使用本工艺明确配置的起止记录，已有直接耗时时核对后保留纸单原值。 */
    private void calculateDurations(Catalog catalog){
        for(var metric:catalog.metrics){
            if(!"DURATION".equals(metric.get("input_type"))||metric.get("point_code")!=null)continue;
            var run=runs.get(metric.get("step_code"));
            if(run==null)continue;
            var start=readings.get(new Key(run.id,(UUID)metric.get("duration_start_id"),null,1));
            var end=readings.get(new Key(run.id,(UUID)metric.get("duration_end_id"),null,1));
            if(start==null||end==null)continue;
            String name=(String)metric.get("name");
            try{
                var minutes=ProductionRecords.durationMinutes(start.eventTime,end.eventTime,name);
                var key=new Key(run.id,(UUID)metric.get("metric_id"),null,1);
                var original=readings.get(key);
                if(original==null){
                    readings.put(key,new Reading("ONCE","min",minutes,null,Timestamp.from(end.eventTime),null,null,null,null));
                }else if(minutes.compareTo(original.number)!=0){
                    errors.add(original.line.issue("实测值","「"+name+"」与起止时间计算的 "+minutes.toPlainString()+" 分钟不一致，请核对原件"));
                }
            }catch(ApiFault invalid){errors.add(end.line.issue("实测值",invalid.getMessage()));}
        }
    }

    /** 历史记录没有在产节点事件、岗位、放行或报警。空时间不使用导入时间代替。 */
    UUID save(Sql db,Actor actor,Map<String,Object> version,String source){
        String route=(String)version.get("route_code");
        UUID batch=UUID.randomUUID(),user=actor.userId();
        var last=runs.values().stream().max(Comparator.comparingInt(r->(Integer)r.step.get("seq")));
        db.update("""
            INSERT INTO portal.production_batch(id,product_id,route_code,product_name,batch_no,node_key,created_by,
                entry_mode,data_origin,recipe_version,history_date,record_no,qc_document_no,qc_result)
            VALUES(?,?,?,?,?,?,?,'STRUCTURED',?,?,?,nullif(?,''),nullif(?,''),nullif(?,''))
            """,batch,version.get("product_id"),route,version.get("name"),no,last.map(r->r.step.get("key")).orElse("instruction"),
            user,source,version.get("version"),historyDate,
            header.value("批记录号"),header.value("成品报告号"),header.value("成品结论"));
        for(var run:runs.values()){
            var e=run.device;
            db.update("""
                INSERT INTO portal.production_step_run(id,batch_id,route_code,node_key,execution_site,equipment_id,equipment_snapshot,state)
                VALUES(?,?,?,?,?,?,?,'HISTORY')
                """,run.id,batch,route,run.step.get("key"),run.step.get("execution_site"),
                e==null?null:e.get("id"),e==null?null:e.get("code")+" · "+e.get("name"));
        }
        requests.forEach((req,id)->db.update("""
            INSERT INTO portal.production_test_request(id,run_id,batch_id,point_id,seq,recorded_by) VALUES(?,?,?,?,?,?)
            """,id,req.run,batch,req.point,req.seq,user));
        rounds.forEach((round,id)->{
            var result=results.get(id);
            db.update("""
                INSERT INTO portal.production_test_round(id,request_id,batch_id,run_id,round_no,report_no,finished_at,conclusion,recorded_by)
                VALUES(?,?,?,?,?,nullif(?,''),?,?,?)
                """,id,round.request,batch,result.run,round.seq,result.document,result.finished,result.conclusion,user);
        });
        readings.forEach((key,value)->{
            UUID id=UUID.randomUUID();
            db.update("INSERT INTO portal.production_reading(id,run_id,metric_id,mode,round_id,occurrence) VALUES(?,?,?,?,?,?)",
                id,key.run,key.metric,value.mode,key.round,key.occurrence);
            db.update("""
                INSERT INTO portal.production_reading_revision(reading_id,rev,numeric_value,text_value,unit,point_id,point_tag,measured_at,recorded_by)
                VALUES(?,1,?,?,?,?,?,?,?)
                """,id,value.number,value.text,value.unit,value.point,value.tag,value.time,user);
        });
        return batch;
    }
}
