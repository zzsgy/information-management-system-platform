package com.company.platform.meeting;

import com.company.platform.*;
import com.company.platform.intake.ImportWorkbook;
import com.company.platform.intake.MeetingPictures;
import com.company.platform.intake.MeetingReportWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 会议工作簿按本场勾选项生成，代填沿用会前材料的业务校验和存储。 */
@Service
public class MeetingWorkbooks {
    /** 导出截止时间与会议页面使用同一时区。 */
    private static final DateTimeFormatter EXPORT_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"));
    /** 一份填报表的一个可独立覆盖的材料栏目。 */
    private record Prepared(String kind, List<Integer> rows, Map<String, Object> payload,
                            List<Map<String, Object>> entries) {}

    private final MeetingBookings bookings;
    private final Sql db;

    public MeetingWorkbooks(MeetingBookings bookings, Sql db) {
        this.bookings = bookings;
        this.db = db;
    }

    /** 仅发起人可下载；填报模板写入会议标识，不能用于其他会议。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public byte[] download(Actor actor, UUID id, boolean template) {
        var meeting = db.required("SELECT * FROM portal.meeting_booking WHERE id=? AND organizer_id=?", id, actor.userId());
        if (template) {
            if (meeting.get("cancelled_at") != null) throw ApiFault.conflict("会议已取消");
            // 部门名称允许重复，重名时列出唯一的部门编码，导入后仍能对应到同一部门。
            var departments = db.rows("""
                    SELECT CASE WHEN count(*) OVER (PARTITION BY name)>1 THEN code ELSE name END AS label
                    FROM iam.department WHERE status='ACTIVE' ORDER BY sort_order,name,code
                    """).stream().map(row -> (String) row.get("label")).toList();
            return MeetingReportWorkbook.template(id, departments);
        }
        var kinds = new HashSet<Object>(types(meeting));
        var materials = new ArrayList<>(meetingMaterials(id));
        for (var table : bookings.addedCoordinationTables(meeting))
            materials.add(Sql.map("kind", "COORDINATION", "attendee_id", table.get("attendeeId"),
                    "payload", Crypto.json(table.get("data"))));
        materials.forEach(material -> kinds.add(material.get("kind")));
        var columns = columns(kinds);
        columns.addAll(1, List.of("name|填报人", "departmentName|填报部门"));
        if (kinds.contains("COORDINATION")) {
            columns.addAll(List.of("conclusion|会议结论", "assignee|责任人", "dueAt|截止时间"));
        }
        columns.add("meetingDecision|会议决议");
        var rows = exportRows(id, meeting, materials);
        for (String field : List.of("report", "plan")) {
            if (rows.stream().anyMatch(row -> row.containsKey(field + "Images"))) {
                String label = field.equals("report") ? "上周工作内容" : "本周工作计划";
                columns.add(columns.indexOf(field + "|" + label) + 1, field + "Images|" + label + "图片");
            }
        }
        return ImportWorkbook.meetingWorkbook("会议汇总", Objects.toString(meeting.get("subject")), columns, rows);
    }

    /** 按一位填报人归档。新增邀请与材料写入一起提交，预检只返回待确认变化。 */
    @Transactional
    public Map<String, Object> importMaterials(Actor actor, UUID id, UUID request, Map<String, Object> body) {
        Inputs.only(body, "file", "preview", "overwrite");
        String file = Inputs.text(body, "file", 5_592_408);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(file);
        } catch (IllegalArgumentException invalid) {
            throw ApiFault.invalid("会议 Excel 文件编码无效");
        }
        if (body.containsKey("preview")) bookings.lockWorkbookImport(actor);
        var meeting = bookings.owned(actor, id);
        boolean started = meeting.get("actual_started_at") != null;
        var report = MeetingReportWorkbook.read(bytes, id);
        var author = resolveEmployee(report.author(), "「协调事宜」第 2 行的填报人");
        var user = (UUID) author.get("user_id");
        if (user.equals(actor.userId())) throw ApiFault.invalid("会议发起人不能作为本场受邀员工导入");
        var invite = db.one("SELECT id,reply,removed_at FROM portal.meeting_attendee WHERE meeting_id=? AND user_id=?", id, user);
        boolean newInvitee = invite == null || invite.get("removed_at") != null;
        if (!started && !newInvitee && "DECLINED".equals(invite.get("reply")))
            throw ApiFault.invalid("该员工已拒绝本场会议，请先确认其参会安排");

        var errors = new ArrayList<String>();
        var prepared = new ArrayList<Prepared>();
        prepareText(prepared, errors, author, "REPORT", report.work());
        prepareText(prepared, errors, author, "WEEKLY_PLAN", report.plan());
        var lines = new ArrayList<Integer>();
        var entries = new ArrayList<Map<String, Object>>();
        for (var row : report.coordination()) {
            try {
                var values = row.values();
                if (values.containsKey("author") && !user.equals(resolveEmployee(
                        Inputs.text(values, "author", 128), "填报人").get("user_id")))
                    throw ApiFault.invalid("同一份表只能填写一位员工");
                Object department = values.get("authorDepartment");
                if (department != null && !department.equals(author.get("department")) && !department.equals(author.get("department_code")))
                    throw ApiFault.invalid("填报部门与员工档案不一致");
                // 员工常用斜杠表示无事项；只跳过整行占位，实际事项仍走完整校验。
                if (values.entrySet().stream().allMatch(cell -> switch (cell.getKey()) {
                    case "author", "authorDepartment" -> true;
                    default -> "/".equals(cell.getValue()) || "／".equals(cell.getValue());
                })) continue;
                entries.add(coordination(values));
                lines.add(row.number());
            } catch (ApiFault fault) {
                errors.add("「协调事宜」第 " + row.number() + " 行：" + fault.getMessage());
            }
        }
        if (entries.size() > 30) errors.add("「协调事宜」最多填写 30 条");
        else if (!entries.isEmpty()) prepared.add(new Prepared("COORDINATION", lines,
                bookings.addMaterialAuthor(Sql.map("rows", entries), author), entries));
        if (prepared.isEmpty() && errors.isEmpty() && !types(meeting).equals(List.of("COORDINATION")))
            errors.add("请至少填写一项会议材料");

        var current = new HashMap<String, Object>();
        if (invite != null) {
            for (var row : db.rows("SELECT kind,payload::text AS payload FROM portal.meeting_material WHERE attendee_id=?",
                    invite.get("id"))) current.put((String) row.get("kind"), row.get("payload"));
        }
        var snapshot = new LinkedHashMap<String, Object>();
        snapshot.put("user", user);
        snapshot.put("invitation", invite);
        snapshot.put("started", started);
        for (var group : prepared) snapshot.put(group.kind(), current.get(group.kind()));
        String preview = Crypto.hash(Crypto.hash(file) + Crypto.json(snapshot));
        if (!body.containsKey("preview")) {
            return Sql.map("preview", preview, "errors", errors, "newInvitee", newInvitee && !started, "started", started,
                    "employeeNo", author.get("employee_no"), "name", author.get("name"),
                    "materials", prepared.stream().map(group -> Sql.map(
                            "key", group.kind(), "rows", group.rows(), "kind", group.kind(),
                            "employeeNo", author.get("employee_no"), "name", author.get("name"),
                            "conflict", current.containsKey(group.kind()), "content", group.entries())).toList());
        }
        if (!preview.equals(Inputs.text(body, "preview", 64))) throw ApiFault.conflict("填报内容已变化，请重新预览");
        if (!errors.isEmpty()) throw ApiFault.invalid("请修正文件中的问题后重新预览");
        var kinds = prepared.stream().map(Prepared::kind).toList();
        if (!(body.getOrDefault("overwrite", List.of()) instanceof List<?> overwrite) || !kinds.containsAll(overwrite))
            throw ApiFault.invalid("覆盖选项须对应预览中的材料");
        UUID attendeeId = invite == null ? null : (UUID) invite.get("id");
        if (newInvitee) attendeeId = started ? bookings.registerWeeklyWorkbookAuthor(id, user, attendeeId)
                : bookings.inviteWorkbookEmployee(actor, id, meeting, user);
        int imported = 0;
        for (var group : prepared) {
            if (current.containsKey(group.kind()) && !overwrite.contains(group.kind())) continue;
            // 会中结论及待办按原行号关联，补录只在末尾追加新行。
            if (started && group.kind().equals("COORDINATION") && current.containsKey(group.kind())) {
                var rows = new ArrayList<JsonNode>();
                Crypto.JSON.readTree(current.get(group.kind()).toString()).path("rows").forEach(rows::add);
                var original = new HashSet<>(rows);
                int previousCount = rows.size();
                for (var entry : group.entries()) {
                    JsonNode row = Crypto.JSON.valueToTree(entry);
                    if (!original.contains(row)) rows.add(row);
                }
                if (rows.size() == previousCount) continue;
                group.payload().put("rows", rows);
            }
            group.payload().put("source", "EXCEL");
            bookings.storeMaterial(attendeeId, group.kind(), group.payload());
            imported++;
        }
        if (imported > 0 || newInvitee) bookings.event(actor, request, id, "MEETING_MATERIALS_IMPORT");
        return Sql.map("imported", imported, "skipped", prepared.size() - imported, "inviteeAdded", newInvitee && !started);
    }

    /** 精确匹配工号，姓名复核避免材料归错员工。 */
    Map<String, Object> resolveEmployee(String value, String field) {
        var match = EMPLOYEE_LABEL.matcher(value.strip());
        if (!match.matches()) throw ApiFault.invalid(field + "请填写姓名和工号，例如 张三 BLK27001");
        var employee = bookings.workbookEmployee(match.group(2));
        if (employee == null || !match.group(1).strip().equals(employee.get("name")))
            throw ApiFault.invalid(field + "的姓名或工号与有效员工档案不符");
        return employee;
    }

    /** 在预检中保留工作表名称和正文单元格，便于员工退回修正。 */
    private void prepareText(List<Prepared> prepared, List<String> errors,
            Map<String, Object> author, String kind, String text) {
        if (text == null) return;
        var value = Sql.map("text", text);
        try {
            prepared.add(new Prepared(kind, List.of(2), bookings.addMaterialAuthor(Sql.map("text", Inputs.text(value, "text", 8000)), author), List.of(value)));
        } catch (ApiFault fault) {
            errors.add("「" + ("REPORT".equals(kind) ? "上周工作内容" : "本周工作计划") + "」A2：" + fault.getMessage());
        }
    }

    private static final java.util.regex.Pattern EMPLOYEE_LABEL = java.util.regex.Pattern.compile("^(.+?)[\\s+＋（(]+([A-Za-z0-9-]{1,64})[）)]?$");

    /** 周会汇总接受多个在职责任人，姓名仅在匹配唯一时可直接使用。 */
    Map<String, Object> weeklyCoordination(Map<String, Object> values, Set<UUID> departments) {
        var assignees = new LinkedHashSet<UUID>();
        String names = MeetingBookings.optional(values, "assignee", 3000);
        if (names != null) {
            for (var raw : names.split("[、,，;；\\r\\n]+")) {
                String name = raw.strip();
                if (name.isEmpty()) continue;
                UUID id = EMPLOYEE_LABEL.matcher(name).matches()
                        ? (UUID) resolveEmployee(name, "责任人").get("user_id")
                        : bookings.namedCoordinationAssignee(name, departments);
                assignees.add(id);
            }
        }
        return coordination(values, departments, assignees);
    }

    /** 个人填报模板逐人提交，仍要求一位已填写姓名和工号的责任人。 */
    private Map<String, Object> coordination(Map<String, Object> values) {
        String department = Inputs.text(values, "department", 128);
        var matches = db.rows("SELECT id FROM iam.department WHERE status='ACTIVE' AND (code=? OR name=?)", department, department);
        if (matches.size() != 1) throw ApiFault.invalid("请填写有效且唯一的配合部门名称或编码");
        if (!values.containsKey("assignee")) throw ApiFault.invalid("请填写责任人的姓名和工号");
        UUID assignee = (UUID) resolveEmployee(Inputs.text(values, "assignee", 128), "责任人").get("user_id");
        return coordination(values, Set.of((UUID) matches.getFirst().get("id")), Set.of(assignee));
    }

    private Map<String, Object> coordination(Map<String, Object> values, Set<UUID> departments, Set<UUID> assignees) {
        String category = switch (Objects.toString(values.get("category"), "")) {
            case "需公司协调" -> "COMPANY";
            case "需其他部门配合" -> "DEPARTMENT";
            default -> throw ApiFault.invalid("请选择事项类别「需公司协调」或「需其他部门配合」");
        };
        return bookings.coordinationRow(Sql.map("category", category, "subject", values.get("subject"),
                "support", values.get("support"), "expected", values.get("expected")), departments, assignees);
    }


    /** 汇总保留填报人信息，配合部门与责任人优先展示发起人改派结果。 */
    private List<Map<String, Object>> exportRows(UUID id, Map<String, Object> meeting, List<Map<String, Object>> materials) {
        var results = new HashMap<Object, Map<String, Object>>();
        for (var result : bookings.coordinationResults(meeting)) results.put(result.get("key"), result);
        var employeeRows = new LinkedHashMap<Object, Map<String, Object>>();
        var itemsByEmployee = new LinkedHashMap<Object, List<Map<String, Object>>>();
        for (var material : materials) {
            var payload = Crypto.JSON.readTree(material.get("payload").toString());
            var author = Sql.map("employeeNo", material.get("employee_no"),
                    "name", value(payload.path("author"), "name"), "departmentName", value(payload.path("author"), "department"));
            switch (material.get("kind").toString()) {
                case "REPORT", "WEEKLY_PLAN" -> {
                    var line = employeeRows.computeIfAbsent(author.get("employeeNo"), key -> new LinkedHashMap<>(author));
                    exportNarrative(line, material, payload);
                }
                case "TOPICS" -> { }
                case "COORDINATION" -> {
                    int index = 0;
                    for (var row : payload.path("rows")) {
                        var line = new LinkedHashMap<>(author);
                        line.put("category", "COMPANY".equals(value(row, "category")) ? "需公司协调" : "需其他部门配合");
                        line.put("coord", value(row, "subject"));
                        for (String field : List.of("support", "expected")) line.put(field, value(row, field));
                        var result = results.get(material.get("attendee_id") + ":" + index);
                        line.put("department", result != null && result.get("department") != null
                                ? result.get("department") : value(row, "department"));
                        line.put("assignee", result != null && result.get("assigneeName") != null
                                ? result.get("assigneeName") : value(row, "assigneeName"));
                        if (result != null) {
                            line.put("conclusion", result.get("conclusion"));
                            line.put("coord", result.get("subject"));
                            for (String field : List.of("expected", "support")) if (result.containsKey(field)) line.put(field, result.get(field));
                            if (result.containsKey("category")) line.put("category", "COMPANY".equals(result.get("category")) ? "需公司协调" : "需其他部门配合");
                            if (result.containsKey("reporterId")) {
                                line.put("name", result.get("reporterName"));
                                line.put("employeeNo", result.get("reporterNo"));
                            }
                            if (result.containsKey("reportingDepartment")) line.put("departmentName", result.get("reportingDepartment"));
                        }
                        String dueAt = result == null ? row.path("dueAt").asText(null) : (String) result.get("dueAt");
                        if (result != null && result.get("deadlineText") instanceof String deadline) line.put("dueAt", deadline);
                        else if (result != null && dueAt != null) line.put("dueAt", EXPORT_TIME.format(Instant.parse(dueAt)));
                        else if (row.hasNonNull("deadlineText")) line.put("dueAt", value(row, "deadlineText"));
                        else if (dueAt != null) line.put("dueAt", EXPORT_TIME.format(Instant.parse(dueAt)));
                        if (result != null && result.get("assigneeDeadlines") instanceof Map<?, ?> deadlines) {
                            var labels = new ArrayList<String>();
                            var people = result.get("assignees") instanceof List<?> options ? options
                                    : List.of(Sql.map("id", result.get("assigneeId"), "name", result.get("assigneeName")));
                            for (var person : people) {
                                var option = (Map<?, ?>) person;
                                Object time = deadlines.get(option.get("id").toString());
                                labels.add(option.get("name") + "：" + (time == null ? "未设置" : EXPORT_TIME.format(Instant.parse(time.toString()))));
                            }
                            if (result.get("deadlineText") instanceof String note && !note.isBlank()) labels.add(note);
                            line.put("dueAt", String.join("\n", labels));
                        }
                        // 改派填报人和会后补录均按最终填报人工号归行。
                        var employeeNo = line.get("employeeNo");
                        employeeRows.computeIfAbsent(employeeNo, key -> Sql.map("employeeNo", employeeNo,
                                "name", line.get("name"), "departmentName", line.get("departmentName")));
                        itemsByEmployee.computeIfAbsent(employeeNo, key -> new ArrayList<>()).add(line);
                        index++;
                    }
                }
                default -> throw new IllegalStateException("无法导出的会议材料类型");
            }
        }
        if (meeting.get("material_types") == null) {
            for (var attendee : bookings.attendees(id)) {
                if (attendee.get("report") == null) continue;
                var line = employeeRows.computeIfAbsent(attendee.get("employee_no"), key ->
                        Sql.map("employeeNo", key, "name", attendee.get("name")));
                line.putIfAbsent("report", FormattedText.preview(attendee.get("report").toString()));
            }
        }
        itemsByEmployee.forEach((employeeNo, items) -> appendCoordinationColumns(employeeRows.get(employeeNo), items));
        var output = new ArrayList<>(employeeRows.values());
        Object savedMinutes = meeting.get("minutes");
        var minutes = Crypto.JSON.readTree(Objects.toString(savedMinutes, "{}"));
        String decision = minutes.path("decisions").asText(null);
        if (meeting.get("minutes_published_at") == null && decision == null)
            decision = bookings.draftDecisions(meeting, meeting.get("live_decisions"));
        if (decision != null && !decision.isBlank()) output.add(Sql.map("meetingDecision", exportText(decision)));
        return output;
    }

    /** 按正文出现顺序嵌入本份材料的图片，同一张图被多次引用时共用一个图号。 */
    private void exportNarrative(Map<String, Object> line, Map<String, Object> material, JsonNode payload) {
        String field = "REPORT".equals(material.get("kind")) ? "report" : "plan";
        line.put(field, value(payload, "text"));
        var references = IMAGE_REFERENCE.matcher(value(payload, "markdown"));
        if (!references.find()) return;
        var available = new HashMap<String, InlineImages.Image>();
        for (var image : db.rows("""
                SELECT image_key, media_type, image_bytes FROM portal.meeting_material_image
                WHERE attendee_id=? AND kind=?
                """, material.get("attendee_id"), material.get("kind"))) {
            available.put(image.get("image_key").toString(), new InlineImages.Image(
                    (String) image.get("media_type"), (byte[]) image.get("image_bytes")));
        }
        var pictures = new LinkedHashMap<String, InlineImages.Image>();
        var numbers = new HashMap<String, Integer>();
        String text = references.replaceAll(match -> {
            String key = match.group(1);
            if (!available.containsKey(key)) return "[图片缺失]";
            pictures.putIfAbsent(key, available.get(key));
            return "〔图" + numbers.computeIfAbsent(key, unused -> pictures.size()) + "〕";
        });
        line.put(field, text);
        if (!pictures.isEmpty()) line.put(field + "Images", new MeetingPictures.Cell(List.copyOf(pictures.values())));
    }

    private static final java.util.regex.Pattern IMAGE_REFERENCE = java.util.regex.Pattern.compile(
            "!\\[[^\\]\\r\\n]*\\]\\((?:inline|feedback)-image/([0-9a-f-]{36})[^)\\r\\n]*\\)");

    /** 同一人多项协调按相同序号展示。空字段跳过其文字，后续事项保留原序号。 */
    private static void appendCoordinationColumns(Map<String, Object> row, List<Map<String, Object>> items) {
        for (String field : List.of("category", "coord", "support", "expected", "department", "conclusion", "assignee", "dueAt", "departmentName")) {
            if (field.equals("departmentName") && items.stream().allMatch(item ->
                    Objects.equals(row.get(field), item.get(field)))) continue;
            var values = new ArrayList<String>();
            for (int i = 0; i < items.size(); i++) {
                String text = Objects.toString(items.get(i).get(field), "");
                if (!text.isBlank()) values.add(items.size() == 1 ? text : (i + 1) + ". " + text);
            }
            if (!values.isEmpty()) row.put(field, String.join("\n", values));
        }
    }

    /** 将会议富文本封装还原为 Excel 文本，换行保留在同一单元格。 */
    private static String exportText(String content) {
        if (!content.startsWith("IMS-RICH-1\n")) return content;
        int markup = content.indexOf('\n', "IMS-RICH-1\n".length());
        if (markup < 0) return content;
        return HtmlUtils.htmlUnescape(content.substring(markup + 1)
                .replaceAll("(?i)<br\\s*/?>|</(?:p|div|li)>", "\n")
                .replaceAll("<[^>]*>", "")).strip();
    }

    /** 读取本场有效邀请下的结构化材料，排序保证导出顺序稳定。 */
    private List<Map<String, Object>> meetingMaterials(UUID id) {
        return db.rows("""
                SELECT m.attendee_id, m.kind, m.payload::text AS payload, u.employee_no
                FROM portal.meeting_material m JOIN portal.meeting_attendee a ON a.id=m.attendee_id
                JOIN iam.user_account u ON u.id=a.user_id
                WHERE a.meeting_id=? AND a.removed_at IS NULL ORDER BY u.employee_no,m.kind
                """, id);
    }

    /** 仅使用发起人开启的材料列，历史自由文本材料仍可汇总导出。 */
    private static List<String> columns(Set<?> types) {
        var columns = new ArrayList<>(List.of("employeeNo|工号"));
        if (types.contains("REPORT")) columns.add("report|上周工作内容");
        if (types.contains("WEEKLY_PLAN")) columns.add("plan|本周工作计划");
        if (types.contains("COORDINATION")) columns.addAll(List.of("category|事项类别（需公司协调／需其他部门配合）",
                "coord|协调或配合事项", "support|需要协调或配合的内容", "expected|期望结果或验收标准", "department|配合部门"));
        return columns;
    }

    private static List<?> types(Map<String, Object> meeting) {
        return meeting.get("material_types") instanceof List<?> types ? types : List.of("REPORT");
    }

    private static String value(JsonNode node, String field) { return node.path(field).asText(""); }
}
