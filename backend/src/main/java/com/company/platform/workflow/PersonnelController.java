package com.company.platform.workflow;

import com.company.platform.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 人员交接 Service API：档案超级管理员办理档案员交接，IT 办理批准后的人员转岗。 */
@RestController @RequestMapping("/api/v1/admin")
public class PersonnelController {
    /** 业务协调器保证任职、事项与审计同事务提交。 */
    private final PersonnelContinuity continuity;
    private final EmployeeDeparture departures;
    private final PendingHandover handovers;
    public PersonnelController(PersonnelContinuity continuity,EmployeeDeparture departures,PendingHandover handovers){
        this.continuity=continuity; this.departures=departures; this.handovers=handovers;
    }
    /** 审批改派人员按原办理人和状态查看未办节点或交接历史。 */
    @GetMapping("/approvals/handovers")
    public Map<String,Object> approvals(@RequestParam Map<String,String> query,HttpServletRequest r){
        return ok(handovers.list(actor(r),false,query),r);
    }
    /** 档案超级管理员查看已停用或已离职人员的遗留草稿及交接历史。 */
    @GetMapping("/archive/draft-handovers")
    public Map<String,Object> drafts(@RequestParam Map<String,String> query,HttpServletRequest r){
        return ok(handovers.list(actor(r),true,query),r);
    }
    /** 按完整工号和申请编号核对审批人，申请人或重复审批人不可选。 */
    @GetMapping("/approvals/handovers/{id}/candidate")
    public Map<String,Object> approver(@PathVariable UUID id,@RequestParam String employeeNo,HttpServletRequest r){
        return ok(handovers.candidate(actor(r),false,id,employeeNo),r);
    }
    /** 按完整工号和草稿编号核对接任人，无该部门目录权时拒绝。 */
    @GetMapping("/archive/draft-handovers/{id}/candidate")
    public Map<String,Object> manager(@PathVariable UUID id,@RequestParam String employeeNo,HttpServletRequest r){
        return ok(handovers.candidate(actor(r),true,id,employeeNo),r);
    }
    /** 需审批改派权与本人再验证。原经办人或状态变化时不得覆盖。 */
    @PostMapping("/approvals/handovers/{id}")
    public Map<String,Object> reassign(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(handovers.transfer(context(r),false,id,body),r);
    }
    /** 需档案超级管理员、档案配置权和本人再验证。版本变化或原人仍在职时拒绝。 */
    @PostMapping("/archive/draft-handovers/{id}")
    public Map<String,Object> takeOver(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(handovers.transfer(context(r),true,id,body),r);
    }
    /** 人员管理可选目标部门，不返回组织管理字段或关系配置。 */
    @GetMapping("/personnel-department-options") public Map<String,Object> departments(HttpServletRequest r){return ok(continuity.departmentOptions(actor(r)),r);}
    /** 最小候选资料；接任人需要在本部门有效任职资格，不能继承原人的个人授权。 */
    @GetMapping("/archive/archivist-handover-options") public Map<String,Object> options(@RequestParam(required=false) String departmentId,HttpServletRequest r){return ok(continuity.options(actor(r),Inputs.nullableUuid(departmentId)),r);}
    /** 只读影响预览，返回人员代次和未完事项摘要以防确认期间变化。 */
    @PostMapping("/archive/archivist-handovers/preview") public Map<String,Object> preview(@RequestBody Map<String,Object> body,HttpServletRequest r){return ok(continuity.preview(actor(r),body),r);}
    /** 再验证绑定 DEPARTMENT / HANDOVER_ARCHIVIST，摘要不一致则整体拒绝。 */
    @PostMapping("/archive/archivist-handovers") public Map<String,Object> handover(@RequestBody Map<String,Object> body,HttpServletRequest r){return ok(continuity.handover(context(r),body),r);}
    /** 交接事件保留原人与实际经办人，历史决定不修改。 */
    @GetMapping("/workflow/assignment-events") public Map<String,Object> events(@RequestParam Map<String,String> query,HttpServletRequest r){return ok(continuity.events(actor(r),query),r);}
    /** IT 仅看转岗影响数量和未交接职责，不获取档案内容。 */
    @GetMapping("/users/{id}/department-change-preview") public Map<String,Object> transferPreview(@PathVariable String id,HttpServletRequest r){return ok(continuity.transferPreview(actor(r),Inputs.uuid(id)),r);}
    /** 再验证绑定 USER / CHANGE_DEPARTMENT，并要求用户版本；旧个人授权和会话原子失效。 */
    @PostMapping("/users/{id}/department-changes") public Map<String,Object> transfer(@PathVariable String id,@RequestBody Map<String,Object> body,HttpServletRequest r){return ok(continuity.transfer(context(r),Inputs.uuid(id),body),r);}
    /** 具名员工离职候选，按姓名或工号查询，并支持已临时停用的员工。 */
    @GetMapping("/employee-departures/candidates")
    public Map<String,Object> departureCandidates(@RequestParam Map<String,String> query,HttpServletRequest r){
        return ok(departures.candidates(actor(r),query),r);
    }
    /** 核对撤权影响，提交时绑定该员工和账号版本。 */
    @GetMapping("/users/{id}/departure-preview")
    public Map<String,Object> departurePreview(@PathVariable UUID id,HttpServletRequest r){
        return ok(departures.preview(actor(r),id),r);
    }
    /** 以本人再验证凭据提交员工离职，成功后返回独立归档编号。 */
    @PostMapping("/users/{id}/departure")
    public Map<String,Object> depart(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(departures.depart(context(r),id,body),r);
    }
    /** 仅平台 IT 人员管理员可查询已生效的离职主档。 */
    @GetMapping("/employee-departures")
    public Map<String,Object> departureHistory(@RequestParam Map<String,String> query,HttpServletRequest r){
        return ok(departures.history(actor(r),query),r);
    }
    /** 平台 IT 以绑定离职档案的再验证补办遗留责任交接；接手人必须仍在职。 */
    @PostMapping("/employee-departures/{id}/handovers")
    public Map<String,Object> transferRemaining(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r){
        return ok(departures.transferRemaining(context(r),id,body),r);
    }
    /** 分页读取指定员工独立保存的历史快照。 */
    @GetMapping("/employee-departures/{id}/records")
    public Map<String,Object> departureRecords(@PathVariable UUID id,@RequestParam Map<String,String> query,HttpServletRequest r){
        return ok(departures.records(actor(r),id,query),r);
    }
    /** 身份只来自 HTTPS 会话边界。 */
    private Actor actor(HttpServletRequest r){if(r.getAttribute(HttpBoundary.ACTOR) instanceof Actor a)return a;throw ApiFault.session();}
    /** 幂等操作号与预期版本阻止重复交接和覆盖他人的最新配置。 */
    private Commands.Context context(HttpServletRequest r){String version=r.getHeader("X-Expected-Version");return new Commands.Context(actor(r),ApiController.requestId(r),Inputs.uuid(r.getHeader("X-Operation-Id")),r.getMethod()+" "+r.getRequestURI(),r.getHeader("X-Reauth-Token"),version==null?null:Inputs.integer(version,0,1,Integer.MAX_VALUE));}
    /** 包装实际事务结果并保留请求追踪号。 */
    private Map<String,Object> ok(Object value,HttpServletRequest r){return ApiController.envelope("OK","操作成功",value,ApiController.requestId(r));}
}
