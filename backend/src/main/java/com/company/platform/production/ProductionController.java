package com.company.platform.production;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 生产全链路接口复用平台 Cookie、CSRF、请求号与统一 JSON 响应。 */
@RestController
@RequestMapping("/api/v1/production")
public class ProductionController {
    private final Production service;
    private final ProductionTemplates templates;
    private final ProductionHistory history;
    public ProductionController(Production service,ProductionTemplates templates,ProductionHistory history) {
        this.service=service; this.templates=templates; this.history=history;
    }

    /** 仅历史导入岗返回已授权车间的结构化版本，未分配车间返回空列表。 */
    @GetMapping("/history")
    public Map<String,Object> versions(HttpServletRequest r){
        return ok(Sql.map("items",history.versions(actor(r))),r);
    }
    /** 按产品与不可变路线取补录列及可选项。无对应关系或车间范围时返回 404。 */
    @GetMapping("/history/fields")
    public Map<String,Object> fields(@RequestParam UUID productId,@RequestParam String routeCode,HttpServletRequest r){
        return ok(history.fields(actor(r),productId,routeCode),r);
    }
    /** 与补录共用版本和车间范围。模板首行绑定产品和路线，下载内容不含预警规则。 */
    @GetMapping("/history/template")
    public ResponseEntity<byte[]> template(@RequestParam UUID productId,@RequestParam String routeCode,HttpServletRequest r){
        return ResponseEntity.ok().header("Cache-Control","no-store").header("Content-Disposition","attachment; filename=production-history.xlsx")
            .contentType(MediaType.parseMediaType(com.company.platform.intake.ImportWorkbook.MEDIA))
            .body(history.template(actor(r),productId,routeCode));
    }
    /** 预检本人上传且已检测的工作簿。版本不符拒绝整份文件，业务错误按总批号返回。 */
    @PostMapping("/history/preview")
    public Map<String,Object> preview(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.importHistory(actor(r),op(r),ApiController.requestId(r),"PREVIEW",null,body),r);
    }
    /** 仅导入岗可一次提交一个批号。材料有误时返回未写入的回执。 */
    @PostMapping("/history/manual")
    public Map<String,Object> manual(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.importHistory(actor(r),op(r),ApiController.requestId(r),"MANUAL",null,body),r);
    }
    /** 按本人任务号确认，重试返回原结果。预检失败的批次须修正后重传。 */
    @PostMapping("/history/{id}/commit")
    public Map<String,Object> commit(@PathVariable UUID id,HttpServletRequest r){
        return ok(service.importHistory(actor(r),op(r),ApiController.requestId(r),"COMMIT",id,Map.of()),r);
    }
    /** 任务回执含原始错误值，仅本人在原授权范围内可查。 */
    @GetMapping("/history/{id}")
    public Map<String,Object> report(@PathVariable UUID id,HttpServletRequest r){return ok(history.report(actor(r),id),r);}
    /** 导入岗按版本和总批号片段查同车间历史记录，最多 100 批。 */
    @GetMapping("/history/batches")
    public Map<String,Object> ledger(@RequestParam UUID productId,@RequestParam String routeCode,@RequestParam(defaultValue="") String search,HttpServletRequest r){
        return ok(Sql.map("items",history.ledger(actor(r),productId,routeCode,search)),r);
    }
    /** 返回授权批次的只读测量与检验轮次，在线批次与范围外批次均返回 404。 */
    @GetMapping("/history/batches/{id}")
    public Map<String,Object> historyBatch(@PathVariable UUID id,HttpServletRequest r){return ok(history.detail(actor(r),id),r);}

    /** 按不可变路线版本读取生产表单。须有生产查看权，未知版本返回 404。 */
    @GetMapping("/routes/{code}/steps")
    public Map<String,Object> steps(@PathVariable String code,HttpServletRequest r){
        return ok(Sql.map("items",templates.steps(actor(r),code)),r);
    }
    /** 旧设备报警只对批次管理岗开放，传入批次标识可取该批完整历史。 */
    @GetMapping("/alarms")
    public Map<String,Object> alarms(@RequestParam(required=false) UUID batchId,HttpServletRequest r){
        return ok(Sql.map("items",service.equipmentAlarms(actor(r),batchId)),r);
    }
    /** 领导可查看本人获授权车间的结构化批次，撤权时拒绝读取。 */
    @GetMapping("/leader/batches")
    public Map<String,Object> leaderBatches(HttpServletRequest r){
        return ok(Sql.map("items",service.leaderBatches(actor(r))),r);
    }
    /** 一次读取当前批、五个对照批和一个点选批。越权批号不返回记录。 */
    @GetMapping("/leader/batches/records")
    public Map<String,Object> leaderRecords(@RequestParam List<UUID> ids,HttpServletRequest r){
        return ok(Sql.map("items",service.leaderRecords(actor(r),ids)),r);
    }
    /** 单批追溯要求领导及车间权限。未获领导授权返回 403，批次不存在或超出车间范围统一返回 404。 */
    @GetMapping("/leader/batches/{id}/trace")
    public Map<String,Object> leaderTrace(@PathVariable UUID id,HttpServletRequest r){
        return ok(service.leaderTrace(actor(r),id),r);
    }
    /** 授权生产工序下各监测子项的本批代表值及前五个可比批次，历史偏离不触发预警。 */
    @GetMapping("/leader/batches/{id}/references")
    public Map<String,Object> leaderReferences(@PathVariable UUID id,HttpServletRequest r){
        return ok(Sql.map("items",service.leaderReferences(actor(r),id)),r);
    }
    /** 按领导授权车间查询 1 至 20 个同组子项。来源可选全部、在线或历史，批数最多 30，日期为上海当地日期。 */
    @GetMapping("/leader/trends")
    public Map<String,Object> leaderTrends(@RequestParam List<UUID> ids,@RequestParam(defaultValue="10") int limit,
            @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to,
            @RequestParam(required=false) UUID batchId,@RequestParam(defaultValue="ALL") String source,HttpServletRequest r){
        return ok(Sql.map("items",service.leaderTrends(actor(r),ids,limit,from,to,batchId,source)),r);
    }
    @GetMapping("/leader/overview")
    public Map<String,Object> board(HttpServletRequest r){return ok(service.board(actor(r)),r);}
    @GetMapping("/leader/recipients")
    public Map<String,Object> recipients(HttpServletRequest r){return ok(Sql.map("items",service.recipients(actor(r))),r);}
    @PostMapping("/leader/site-owner")
    public Map<String,Object> setOwner(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.setOwner(actor(r),op(r),ApiController.requestId(r),body),r);
    }
    @GetMapping("/leader/schedule/{id}")
    public Map<String,Object> timing(@PathVariable UUID id,HttpServletRequest r){return ok(service.timing(actor(r),id),r);}
    @PostMapping("/leader/schedule/{id}")
    public Map<String,Object> schedule(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.schedule(actor(r),op(r),ApiController.requestId(r),id,body),r);
    }
    @PostMapping("/leader/transfer")
    public Map<String,Object> transfer(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.transfer(actor(r),op(r),ApiController.requestId(r),body),r);
    }
    @GetMapping("/follow/{id}")
    public Map<String,Object> follow(@PathVariable UUID id,HttpServletRequest r){return ok(service.follow(actor(r),id),r);}
    @PostMapping("/follow/{id}")
    public Map<String,Object> respond(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.respond(actor(r),op(r),ApiController.requestId(r),id,body),r);
    }

    /** 按实际车间列出待处理预警，done=true 单独查历史，无查看权或车间范围返回 403。 */
    @GetMapping("/leader/alerts")
    public Map<String,Object> leaderAlerts(@RequestParam(defaultValue="false") boolean done,HttpServletRequest r){
        var actor=actor(r);
        return ok(Sql.map("items",done?service.handledAlerts(actor):service.leaderAlerts(actor)),r);
    }
    /** 仅返回本人授权范围内的触发快照及处理轨迹。 */
    @GetMapping("/leader/alerts/{id}")
    public Map<String,Object> leaderAlert(@PathVariable UUID id,HttpServletRequest r){
        return ok(service.leaderAlert(actor(r),id),r);
    }
    /** 处理岗按预警版本确认、备注或处理。重复操作号复用回执，过期版本返回冲突。 */
    @PostMapping("/leader/alerts/{id}/actions")
    public Map<String,Object> handleAlert(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.handleAlert(actor(r),op(r),ApiController.requestId(r),id,body),r);
    }
    /** 仅领导授权范围内的数值指标、已核位号和规则版本。 */
    @GetMapping("/leader/rules")
    public Map<String,Object> leaderRules(HttpServletRequest r){return ok(service.leaderRules(actor(r)),r);}
    /** 维护岗按当前版本设定标准值、上下限或停用规则，越权、标准值越界和版本冲突均不写入。 */
    @PostMapping("/leader/rules")
    public Map<String,Object> saveRule(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.saveRule(actor(r),op(r),ApiController.requestId(r),body),r);
    }
    /** 精确到工艺版本的指标可比值，可选批次。按执行地点或岗位过滤，不返回阈值。 */
    @GetMapping("/trends")
    public Map<String,Object> trends(@RequestParam UUID metricId,@RequestParam(required=false) UUID batchId,HttpServletRequest r){
        return ok(Sql.map("items",service.trends(actor(r),metricId,batchId)),r);
    }
    /** 生产岗位选择产品及人员。 */
    @GetMapping("/catalog")
    public Map<String,Object> catalog(HttpServletRequest r){return ok(service.catalog(actor(r)),r);}

    /** 有生产查看权时按登记权和负责范围返回本人可编辑的草稿及版本。 */
    @GetMapping("/product-drafts")
    public Map<String,Object> productDrafts(HttpServletRequest r){
        return ok(Sql.map("items",service.productDrafts(actor(r))),r);
    }

    /** 登记岗指定负责人后可暂存未完成工艺，负责人可续存本人任务。草稿版本冲突返回 409。 */
    @PostMapping("/product-drafts")
    public Map<String,Object> saveProductDraft(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.saveProductDraft(actor(r),op(r),ApiController.requestId(r),body),r);
    }

    /** 登记岗或负责人凭草稿标识及 draftVersion 放弃编辑，不影响当前工艺。 */
    @PostMapping("/product-drafts/{id}/discard")
    public Map<String,Object> discardProductDraft(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.discardProductDraft(actor(r),op(r),ApiController.requestId(r),id,body),r);
    }

    /** 登记岗可直接启用，负责人须附所指派新产品草稿的标识和版本。 */
    @PostMapping("/products")
    public Map<String,Object> product(@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.product(actor(r),op(r),ApiController.requestId(r),null,body),r);
    }
    /** 登记岗或原产品负责人提交当前产品版本和在编草稿版本，版本过期返回 409。 */
    @PutMapping("/products/{id}")
    public Map<String,Object> product(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.product(actor(r),op(r),ApiController.requestId(r),id,body),r);
    }
    /** 服务端依据批次绑定的负责人办理，操作号重试不会产生第二次交接。 */
    @PostMapping("/batches/{id}/jobs/{action}")
    public Map<String,Object> job(@PathVariable UUID id,@PathVariable String action,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.job(actor(r),op(r),ApiController.requestId(r),id,action,body),r);
    }
    /** 使用与下载相同的原件授权，展开受支持的电子文档供岗位核对。 */
    @GetMapping("/batches/{id}/attachments/{attachmentId}/text")
    public Map<String,Object> preview(@PathVariable UUID id,@PathVariable UUID attachmentId,HttpServletRequest r) throws java.io.IOException {
        var file=service.download(actor(r),id,attachmentId,ApiController.requestId(r));
        if(java.nio.file.Files.size(file.path())>16L*1024*1024)throw ApiFault.invalid("文件较大，请下载原件核对");
        String extension=file.name().substring(file.name().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        var contents=com.company.platform.technical.TechnicalArticleImport.read(extension,java.nio.file.Files.readAllBytes(file.path()));
        return ok(contents,r);
    }
    /** 生产查看权可读取启用设备；持管理权时一并返回停用项。 */
    @GetMapping("/equipment")
    public Map<String,Object> equipment(HttpServletRequest r) {return ok(service.equipment(actor(r)),r);}
    /** 管理员新增设备；同车间编号重复返回冲突，操作号重试复用回执。 */
    @PostMapping("/equipment")
    public Map<String,Object> createEquipment(@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(service.saveEquipment(actor(r),op(r),ApiController.requestId(r),null,body),r);
    }
    /** 管理员按原版本更新设备及启用状态；过期版本返回冲突，已有批次和报警仍保留旧编号。 */
    @PutMapping("/equipment/{id}")
    public Map<String,Object> updateEquipment(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(service.saveEquipment(actor(r),op(r),ApiController.requestId(r),Inputs.uuid(id),body),r);
    }
    /** 有生产查看权者可查看企业级批次摘要和报警。 */
    @GetMapping("/overview")
    public Map<String,Object> overview(HttpServletRequest r) {return ok(service.overview(actor(r)),r);}
    /** 只读经营大屏的投产入库、现场动态和当前工序起点。无查询参数，缺少生产查看权返回 403。 */
    @GetMapping("/board-insights")
    public Map<String,Object> boardInsights(HttpServletRequest r) {return ok(service.boardInsights(actor(r)),r);}
    /** 单批详情只返回本人或管理员获准查看的单据。 */
    @GetMapping("/batches/{id}")
    public Map<String,Object> detail(@PathVariable String id,HttpServletRequest r) {return ok(service.detail(actor(r),Inputs.uuid(id)),r);}
    /** 按本批工艺读取步骤和时长，实测及修订按实际岗位、车间或平台只读权限返回。 */
    @GetMapping("/batches/{id}/record-book")
    public Map<String,Object> book(@PathVariable UUID id,HttpServletRequest r){
        return ok(service.recordBook(actor(r),id),r);
    }
    /** 完成领料签字后按版本顺序开始工序，越序或重复开始返回冲突。 */
    @PostMapping("/batches/{id}/runs")
    public Map<String,Object> start(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"START",body),r);
    }
    /** 当前工序的填报岗按步骤或原记录表提交实测，起止齐全时自动计算时长，任一项无效则整次回滚。 */
    @PostMapping("/runs/{id}/readings")
    public Map<String,Object> readings(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"RECORD",body),r);
    }
    /** 携带读数版本和原因修订实测，时间变更联动重算。锁定后须有车间更正权，时长不能直接修订。 */
    @PutMapping("/readings/{id}")
    public Map<String,Object> revise(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"REVISE",body),r);
    }
    @PostMapping("/runs/{id}/interruption")
    public Map<String,Object> interruption(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"INTERRUPTION",body),r);
    }
    /** 当前填报岗位按工序版本结束并锁定，版本过期、缺少必填值或起止时间不完整时不能结束。 */
    @PostMapping("/runs/{id}/finish")
    public Map<String,Object> finish(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"FINISH",body),r);
    }

    /** 发起请验。本工序岗位填写请验点及送样信息，锁定后不能增加。 */
    @PostMapping("/runs/{id}/requests")
    public Map<String,Object> request(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"REQUEST",body),r);
    }
    /** 追加纸质反馈。授权岗位在原请验下增加一轮结果，不能跨表录入。 */
    @PostMapping("/requests/{id}/rounds")
    public Map<String,Object> round(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"ROUND",body),r);
    }
    /** 更正送样信息。所属车间更正岗须提供原因和当前版本。 */
    @PutMapping("/requests/{id}")
    public Map<String,Object> correctRequest(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"CORRECT_REQUEST",body),r);
    }
    /** 更正检验结果。更正岗保留原轮次和变更依据，不替代复检。 */
    @PutMapping("/rounds/{id}")
    public Map<String,Object> correctRound(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"CORRECT_ROUND",body),r);
    }
    /** 发出分装移交。B33 末道工序完成后由原车间办理。 */
    @PostMapping("/batches/{id}/handoffs")
    public Map<String,Object> send(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"SEND",body),r);
    }
    /** 接收分装移交。按总批次 ID 办理，B15 自产不登记虚构的发出方。 */
    @PostMapping("/handoffs/{id}/receive")
    public Map<String,Object> receive(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"RECEIVE",body),r);
    }
    /** 登记后续节点。按当前节点岗位或分装车间授权核对顺序、时间和凭据。 */
    @PostMapping("/batches/{id}/milestones")
    public Map<String,Object> advance(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(service.execution(actor(r),op(r),ApiController.requestId(r),id,"ADVANCE",body),r);
    }

    /** 管理员创建批次，重复批号返回冲突。 */
    @PostMapping("/batches")
    public Map<String,Object> create(@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.createBatch(actor(r),op(r),ApiController.requestId(r),body),r);}
    /** 管理员提交当前版本并登记设备或进度。 */
    @PutMapping("/batches/{id}/node")
    public Map<String,Object> node(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.updateNode(actor(r),op(r),ApiController.requestId(r),Inputs.uuid(id),body),r);}
    /** 管理员选择本批全检资料确认公开摘要，单据关联错误或进度已改变时拒绝。 */
    @PostMapping("/batches/{id}/qc-confirm")
    public Map<String,Object> confirmQc(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.confirmQc(actor(r),op(r),ApiController.requestId(r),Inputs.uuid(id),body),r);}
    /** 岗位人员提交本批一个节点的单据或填写信息，关联本人已检测原件。 */
    @PostMapping("/batches/{id}/submissions")
    public Map<String,Object> submit(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.submit(actor(r),op(r),ApiController.requestId(r),Inputs.uuid(id),body),r);}
    /** 同时核验批次和文件标识；无对应原单或无权限使用同一 404。 */
    @GetMapping("/batches/{id}/attachments/{attachmentId}")
    public ResponseEntity<FileSystemResource> download(@PathVariable String id,@PathVariable String attachmentId,HttpServletRequest r) {
        return attachment(service.download(actor(r),Inputs.uuid(id),Inputs.uuid(attachmentId),ApiController.requestId(r)));
    }
    @GetMapping("/follow/{id}/files/{object}")
    public ResponseEntity<FileSystemResource> file(@PathVariable UUID id,@PathVariable UUID object,HttpServletRequest r){
        return attachment(service.followFile(actor(r),id,object,ApiController.requestId(r)));
    }
    private ResponseEntity<FileSystemResource> attachment(Production.Attachment file){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(file.name(),StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(file.path()));
    }
    /** 管理员手工登记确定或未关联批号的现场报警。 */
    @PostMapping("/alarms")
    public Map<String,Object> alarm(@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.recordAlarm(actor(r),op(r),ApiController.requestId(r),body),r);}
    /** 保留原始报警读数，另外记录恢复时刻。 */
    @PostMapping("/alarms/{id}/resolve")
    public Map<String,Object> resolve(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r) {return ok(service.resolve(actor(r),op(r),ApiController.requestId(r),Inputs.uuid(id),body),r);}
    private Actor actor(HttpServletRequest r){return (Actor)r.getAttribute(HttpBoundary.ACTOR);}
    private UUID op(HttpServletRequest r){return Inputs.uuid(r.getHeader("X-Operation-Id"));}
    private Map<String,Object> ok(Object result,HttpServletRequest r){return ApiController.envelope("OK","操作成功",result,ApiController.requestId(r));}
}
