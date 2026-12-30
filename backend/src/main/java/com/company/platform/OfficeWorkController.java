package com.company.platform;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.*;

/** 行政与党建业务接口。沿用平台会话、CSRF、请求跟踪和统一错误响应。 */
@RestController
@RequestMapping("/api/v1/office")
public class OfficeWorkController {
    /** 只读分页与写事务分别负责数据范围和状态校验。 */
    private final OfficeLists lists;
    private final OfficeService service;

    /** 注入业务查询和办理服务。 */
    public OfficeWorkController(OfficeLists lists, OfficeService service) {
        this.lists = lists;
        this.service = service;
    }

    /** 本项使用或管理权可查。仅支持页码、关键字与单项筛选，非法参数返回 400。 */
    @GetMapping("/{section:vehicles|trips|members|development|events|briefs}")
    public Object list(@PathVariable String section, @RequestParam Map<String,String> params, HttpServletRequest request) {
        var data = lists.read(actor(request), section, params);
        return ApiController.envelope("OK","查询成功",data,ApiController.requestId(request));
    }

    /** 仅导出当前车辆账号可见的单据。传 id 下载单张 A4 PDF 表单，或传 from、to 导出计划出发区间。
     * 参数冲突、日期不完整返回 400，无权限返回 403，不可见的单号返回 404。 */
    @GetMapping("/trip-export")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public ResponseEntity<byte[]> export(@RequestParam Map<String,String> params,HttpServletRequest request) {
        Actor viewer=actor(request);
        OfficeArea.VEHICLE.access(viewer);
        Inputs.only(params,"id","from","to");
        UUID id=params.containsKey("id")?Inputs.uuid(params.get("id")):null;
        var from=OfficeExpenses.day(params.get("from"));
        var to=OfficeExpenses.day(params.get("to"));
        if(id!=null ? params.size()!=1 : from==null || to==null || from.isAfter(to))
            throw ApiFault.invalid("请指定单据，或选择完整有效的计划出发日期范围");
        if(id!=null) {
            // 与批量导出使用同一只读快照和字段裁剪。PDF 不再回查任何人员、价格或行程。
            var rows=new ArrayList<Map<String,Object>>(1);
            lists.exportTrips(viewer,id,null,null,rows::add);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"vehicle-form.pdf\"")
                .contentType(MediaType.APPLICATION_PDF).body(VehiclePdf.build(rows.getFirst()));
        }
        byte[] data=VehicleWorkbook.build(output->lists.exportTrips(viewer,null,from,to,output));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"vehicle-trips.xlsx\"")
            .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .body(data);
    }

    /** UUID 标识单据。行程按当前节点验权，行政经理可更正移除车辆与行程，主管可维护保险和保养，其他业务除签到外要求本项管理权；越权 403、不可见 404、版本或状态冲突 409。 */
    @PutMapping({"/{section:vehicles|trips|development|events|briefs}/{id}", "/{section:vehicles|trips|development|events|briefs}/{id}/{action}"})
    public Object save(@PathVariable String section, @PathVariable UUID id,
                       @PathVariable(required=false) String action, @RequestBody Map<String,Object> body,
                       HttpServletRequest request) {
        UUID trace = ApiController.requestId(request);
        service.write(actor(request), section, id, Objects.requireNonNullElse(action, ""), body, trace);
        return ApiController.envelope("OK","操作成功",Sql.map("id",id),trace);
    }

    /** 不从请求体读取身份，首次设密前禁止访问。 */
    static Actor actor(HttpServletRequest request) {
        if (!(request.getAttribute(HttpBoundary.ACTOR) instanceof Actor actor)) throw ApiFault.session();
        if (actor.setupRequired()) throw ApiFault.denied();
        return actor;
    }
}
