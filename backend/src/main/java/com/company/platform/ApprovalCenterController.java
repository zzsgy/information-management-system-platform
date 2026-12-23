package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 通用审批中心。所有员工接口复用平台会话与 CSRF，管理操作额外验证本人密码。 */
@RestController
@RequestMapping("/api/v1")
public class ApprovalCenterController {
    private final ApprovalCenterService approvals;
    private final Commands commands;

    public ApprovalCenterController(ApprovalCenterService approvals, Commands commands) {
        this.approvals = approvals;
        this.commands = commands;
    }

    /** 所有员工可查已上线流程。按办理人筛选只允许管理人员查询自己可维护的流程。 */
    @GetMapping("/approvals/templates")
    public Object templates(@RequestParam(required=false) UUID approverId,HttpServletRequest r) {
        return ok(approvals.templates(actor(r),approverId),r);
    }

    /** 管理员按完整工号核对拟选审批人，停用或未知工号不可选。 */
    @GetMapping("/admin/approvals/person")
    public Object person(@RequestParam String employeeNo,HttpServletRequest r) {
        return ok(approvals.person(actor(r),employeeNo),r);
    }

    /** 平台 IT 通过一次性再验证后发布模板。同一操作号仅发布一次。 */
    @PostMapping("/admin/approvals/templates")
    public Object publish(@RequestBody Map<String,Object> body,HttpServletRequest r) {
        var actor = actor(r);
        var ctx = new Commands.Context(actor,ApiController.requestId(r),Inputs.uuid(r.getHeader("X-Operation-Id")),
                r.getMethod()+" "+r.getRequestURI(),r.getHeader("X-Reauth-Token"),null);
        return ok(commands.run(ctx,body,"COLLECTION",ApiController.COLLECTION,"CREATE_APPROVAL_TEMPLATE",
                ()->approvals.requireAdmin(actor),()->approvals.create(actor,body),key->Sql.map("id",key)),r);
    }

    /** 管理者按授权范围读取或修改模板；重复提交沿用统一审计与再验证。 */
    @GetMapping("/admin/approvals/templates/{id}")
    public Object editor(@PathVariable UUID id,HttpServletRequest r) {
        return ok(approvals.editor(actor(r),id),r);
    }

    @RequestMapping(value="/admin/approvals/templates/{id}",method={RequestMethod.PUT,RequestMethod.DELETE})
    public Object change(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        var actor=actor(r);
        boolean delete="DELETE".equals(r.getMethod());
        String version=r.getHeader("X-Expected-Version");
        var ctx=new Commands.Context(actor,ApiController.requestId(r),Inputs.uuid(r.getHeader("X-Operation-Id")),
                r.getMethod()+" "+r.getRequestURI(),r.getHeader("X-Reauth-Token"),version==null?null:Inputs.integer(version,0,1,Integer.MAX_VALUE));
        return ok(commands.run(ctx,body,"APPROVAL_TEMPLATE",id,delete?"DELETE_APPROVAL_TEMPLATE":"EDIT_APPROVAL_TEMPLATE",
                ()->approvals.receipt(actor,id,delete),()->approvals.change(ctx,id,body,delete),key->approvals.receipt(actor,key,delete)),r);
    }

    /** 仅返回本人发起、当前待办或已办理的分页记录。 */
    @GetMapping("/approvals/requests")
    public Object requests(@RequestParam String scope,@RequestParam(defaultValue="1") int page,HttpServletRequest r) {
        return ok(approvals.requests(actor(r),scope,page),r);
    }

    /** 只有申请人及此流程指定的审批人可读详情，其他员工收到 404。 */
    @GetMapping("/approvals/requests/{id}")
    public Object detail(@PathVariable UUID id,HttpServletRequest r) {
        return ok(approvals.detail(actor(r),id),r);
    }

    /** 使用稳定编号发起申请，服务端按模板生成节点。 */
    @PutMapping("/approvals/requests/{id}")
    public Object submit(@PathVariable UUID id,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(approvals.submit(actor(r),id,body),r);
    }

    /** 只有当前节点的经办人可提交决定，重复异载荷或越序办理返回冲突。 */
    @PutMapping("/approvals/requests/{id}/steps/{position}")
    public Object decide(@PathVariable UUID id,@PathVariable int position,@RequestBody Map<String,Object> body,HttpServletRequest r) {
        return ok(approvals.decide(actor(r),id,position,body),r);
    }

    /** 认证过滤器提供身份，首次设密前不可读取业务资料。 */
    private static Actor actor(HttpServletRequest r) {
        if (!(r.getAttribute(HttpBoundary.ACTOR) instanceof Actor current)) throw ApiFault.session();
        if (current.setupRequired()) throw ApiFault.denied();
        return current;
    }

    /** 回执携带统一请求编号。 */
    private static Object ok(Object data,HttpServletRequest r) {
        return ApiController.envelope("OK","操作成功",data,ApiController.requestId(r));
    }
}
