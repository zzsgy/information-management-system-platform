package com.company.platform;

import com.company.platform.intake.ImportWorkbook;
import com.company.platform.meeting.MeetingBookings;
import com.company.platform.meeting.MeetingFollowUp;
import com.company.platform.meeting.MeetingWorkbooks;
import com.company.platform.meeting.MeetingWeeklyImports;
import com.company.platform.meeting.MeetingIncompleteExport;
import com.company.platform.portal.PortalWork;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** 在独立 PostgreSQL 调用正式会话和事务服务，验证会议规则与工作台投影。 */
@EnabledIfEnvironmentVariable(named = "IMS_MEETING_INTEGRATION", matches = "yes")
@SpringBootTest(classes = PlatformApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.config.name=platform", "server.ssl.enabled=false", "platform.messaging.schedule-enabled=false",
                "platform.notifications.schedule-enabled=false", "platform.file-worker.enabled=false",
                "platform.scan-intake.worker-enabled=false", "platform.borrow-lifecycle.enabled=false"})
class MeetingIntegrationTest {
    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry registry) {
        String url = Objects.toString(System.getenv("IMS_PLATFORM_DB_URL"), "");
        if (!url.matches("jdbc:postgresql://127\\.0\\.0\\.1:55514/ims_platform_dev_[0-9]+"))
            throw new IllegalStateException("会议验收只能连接独立数据库");
    }

    @Autowired Sql db;
    @Autowired IdentityService identity;
    @Autowired MeetingBookings bookings;
    @Autowired MeetingFollowUp followUp;
    @Autowired MeetingWorkbooks workbooks;
    @Autowired MeetingWeeklyImports weeklyImports;
    @Autowired MeetingIncompleteExport incomplete;
    @Autowired PortalWork portal;

    private Actor admin, organizer, employee, outsider;
    private UUID roomA, roomB, department;

    @BeforeEach
    void arrange() {
        admin = login(System.getenv("IMS_PLATFORM_ADMIN_NO"), System.getenv("IMS_PLATFORM_ADMIN_PASSWORD"));
        department = request();
        db.update("INSERT INTO iam.department(id,code,name) VALUES (?,?,?)",
                department, "MEETING-" + department.toString().substring(0, 8), "会议隔离验收部门");
        organizer = person();
        employee = person();
        outsider = person();
        roomA = bookings.saveRoom(admin, null, request(), Map.of("name", "隔离会议室 A " + request()));
        roomB = bookings.saveRoom(admin, null, request(), Map.of("name", "隔离会议室 B " + request()));
    }

    /** 同一会议流转后只出现在对应分类；当前会议先排正在开，再按预约时间排序。 */
    @Test
    void listFollowsLifecycleAndPaginatesWithinVisibleMatches() {
        LocalDate day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(3);
        Instant midnight = day.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
        var live = meeting(roomA, midnight.minusSeconds(3600), employee);
        live.put("trackFollowUp", true);
        UUID running = bookings.create(organizer, request(), live);
        UUID late = bookings.create(organizer, request(), meeting(roomA, midnight.plusSeconds(7200), employee));
        var near = meeting(roomA, midnight, employee);
        near.put("subject", "进度 A_50%");
        UUID soon = bookings.create(organizer, request(), near);
        UUID cancelled = bookings.create(organizer, request(), meeting(roomA, midnight.plusSeconds(14400), employee));
        bookings.cancel(organizer, cancelled, request(), Map.of("reason", "取消验收"));
        bookings.start(organizer, running, request());

        var first = bookings.list(employee, Map.of("tab", "CURRENT", "pageSize", "2"));
        assertEquals(List.of(running, soon), values(first, "items").stream().map(row -> row.get("id")).toList());
        assertEquals(3L, first.get("total"));
        assertEquals(true, first.get("hasNext"));
        var second = bookings.list(employee, Map.of("tab", "CURRENT", "page", "2", "pageSize", "2"));
        assertEquals(late, values(second, "items").getFirst().get("id"));
        assertEquals(false, second.get("hasNext"));
        assertEquals(0L, bookings.list(outsider, Map.of("tab", "ALL")).get("total"));
        assertEquals(4L, bookings.list(employee, Map.of()).get("total"));
        var filtered = Map.of("tab", "ALL", "subject", "a_50%", "meetingFrom", day.toString(),
                "meetingTo", day.toString(), "kind", "ORDINARY", "urgent", "false");
        assertEquals(soon, values(bookings.list(employee, filtered), "items").getFirst().get("id"));
        assertEquals(3L, bookings.list(employee, Map.of("meetingFrom", day.toString(), "meetingTo", day.toString())).get("total"));
        assertEquals(0L, bookings.list(employee, Map.of("urgent", "true")).get("total"));
        assertEquals(0L, bookings.list(employee, Map.of("kind", "WEEKLY")).get("total"));
        assertEquals(cancelled, values(bookings.list(employee, Map.of("tab", "CANCELLED")), "items").getFirst().get("id"));
        assertThrows(ApiFault.class, () -> bookings.list(employee, Map.of("tab", "PENDING")));
        assertThrows(ApiFault.class, () -> bookings.list(employee, Map.of("meetingFrom", day.plusDays(1).toString(), "meetingTo", day.toString())));

        bookings.end(organizer, running, request());
        assertEquals(running, values(bookings.list(employee, Map.of("tab", "AWAITING_MINUTES")), "items").getFirst().get("id"));
        followUp.saveMinutes(organizer, running, request(), 3, Map.of("publish", true, "decisions", "纪要已核对"));
        assertEquals(running, values(bookings.list(employee, Map.of("tab", "FOLLOW_UP")), "items").getFirst().get("id"));
        followUp.close(organizer, running, request());
        assertEquals(running, values(bookings.list(employee, Map.of("tab", "CLOSED")), "items").getFirst().get("id"));
        assertEquals(2L, bookings.list(employee, Map.of("tab", "CURRENT")).get("total"));
    }

    /** 沿用最近创建的本人会议，仅返回后来仍可用的配置和邀请名单。 */
    @Test
    void latestSettingsReuseOnlyTheOrganizersMostRecentBooking() {
        Instant next = Instant.now().plusSeconds(3600);
        UUID older = bookings.create(organizer, request(), meeting(roomA, next.plusSeconds(7200), employee));
        var last = meeting(roomA, next, employee);
        var inactive = person();
        last.putAll(Map.of("subject", "上次会议", "description", "核对例会资料",
                "attendeeIds", List.of(employee.userId().toString(), inactive.userId().toString()),
                "materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION"),
                "trackFollowUp", true, "shareAll", true));
        UUID id = bookings.create(organizer, request(), last);
        db.update("UPDATE portal.meeting_booking SET created_at=created_at-interval '1 day' WHERE id=?", older);
        bookings.reply(employee, id, request(), Map.of("decision", "DECLINED", "reason", "另有安排"));
        db.update("UPDATE portal.meeting_attendee SET removed_at=CURRENT_TIMESTAMP WHERE meeting_id=? AND user_id=?",
                id, inactive.userId());
        assertNull(bookings.latestSettings(employee));

        var settings = bookings.latestSettings(organizer);
        assertEquals("上次会议", settings.get("subject"));
        assertEquals("核对例会资料", settings.get("description"));
        assertEquals(roomA, settings.get("roomId"));
        assertEquals(true, settings.get("trackFollowUp"));
        assertEquals(true, settings.get("shareAll"));
        assertEquals(last.get("materialTypes"), settings.get("materialTypes"));
        assertFalse(settings.containsKey("startsAt"));
        assertFalse(settings.containsKey("endsAt"));
        var people = values(settings, "attendees");
        assertEquals(List.of(employee.userId()), people.stream().map(person -> person.get("id")).toList());
        assertFalse(people.getFirst().containsKey("reply"));

        var legacy = meeting(roomB, next.plusSeconds(3600), employee);
        legacy.put("collectMaterials", true);
        legacy.put("materialUserIds", List.of(employee.userId().toString()));
        UUID legacyId = bookings.create(organizer, request(), legacy);
        db.update("UPDATE portal.meeting_booking SET created_at=created_at+interval '1 second' WHERE id=?", legacyId);
        var legacySettings = bookings.latestSettings(organizer);
        assertNull(legacySettings.get("materialTypes"));
        assertEquals(true, legacySettings.get("collectMaterials"));
        assertEquals(List.of(employee.userId()), legacySettings.get("materialUserIds"));
    }

    /** 同一发起人可翻页选更早的一场，受邀会议不能作为配置来源。 */
    @Test
    void creationSettingsUseTheSelectedBooking() {
        Instant next = Instant.now().plusSeconds(3600);
        var older = meeting(roomA, next, employee);
        older.putAll(Map.of("subject", "早期例会", "description", "核对早期记录",
                "materialTypes", List.of("REPORT", "COORDINATION"), "trackFollowUp", true, "shareAll", true));
        UUID olderId = bookings.create(organizer, request(), older);
        db.update("UPDATE portal.meeting_booking SET created_at=created_at-interval '1 day' WHERE id=?", olderId);
        var newer = meeting(roomB, next.plusSeconds(3600), outsider);
        newer.put("subject", "近期例会");
        UUID newerId = bookings.create(organizer, request(), newer);
        UUID invitedId = bookings.create(outsider, request(), meeting(roomA, next.plusSeconds(7200), organizer));

        var first = bookings.creationSources(organizer, Map.of("pageSize", "1"));
        assertEquals(newerId, values(first, "items").getFirst().get("id"));
        assertEquals(2L, first.get("total"));
        assertEquals(true, first.get("hasNext"));
        var second = bookings.creationSources(organizer, Map.of("pageSize", "1", "page", "2"));
        var source = values(second, "items").getFirst();
        assertEquals(olderId, source.get("id"));
        assertNotNull(source.get("startsAt"));
        assertEquals(false, second.get("hasNext"));
        assertEquals(List.of(source), values(bookings.creationSources(organizer, Map.of("subject", "早期")), "items"));
        assertEquals(0L, bookings.creationSources(employee, Map.of()).get("total"));
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.creationSettings(organizer, invitedId)).status);
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.creationSettings(employee, olderId)).status);

        var settings = bookings.creationSettings(organizer, olderId);
        assertEquals("早期例会", settings.get("subject"));
        assertEquals("核对早期记录", settings.get("description"));
        assertEquals(roomA, settings.get("roomId"));
        assertEquals(older.get("materialTypes"), settings.get("materialTypes"));
        assertEquals(true, settings.get("trackFollowUp"));
        assertEquals(true, settings.get("shareAll"));
        assertEquals(List.of(employee.userId()), values(settings, "attendees").stream().map(row -> row.get("id")).toList());
        assertFalse(settings.containsKey("startsAt"));
        assertFalse(settings.containsKey("endsAt"));
    }

    /** 次日工作台仍显示跨午夜的房间占用，会议主题和详情链接只提供给可读人。 */
    @Test
    void roomScheduleShowsOccupiedSlotsWithoutExposingPrivateMeetings() {
        var zone = ZoneId.of("Asia/Shanghai");
        LocalDate day = LocalDate.now(zone).plusDays(2);
        Instant midnight = day.atStartOfDay(zone).toInstant();
        var crossMidnight = meeting(roomA, midnight.minusSeconds(900), employee);
        crossMidnight.put("subject", "受邀人员会议");
        UUID meeting = bookings.create(organizer, request(), crossMidnight);

        var cancelled = meeting(roomB, midnight.plusSeconds(1800), employee);
        cancelled.put("subject", "已取消安排");
        UUID cancelledId = bookings.create(organizer, request(), cancelled);
        bookings.cancel(organizer, cancelledId, request(), Map.of("reason", "取消隔离会议"));

        var roomName = db.required("SELECT name FROM portal.meeting_room WHERE id=?", roomA).get("name");
        var cancelledRoom = db.required("SELECT name FROM portal.meeting_room WHERE id=?", roomB).get("name");
        for (LocalDate included : List.of(day.minusDays(1), day)) {
            var attendeeSlots = values(bookings.roomSchedule(employee, included), "items");
            var accessible = attendeeSlots.stream().filter(row -> roomName.equals(row.get("roomName"))).findFirst().orElseThrow();
            assertEquals(meeting, accessible.get("meetingId"));
            assertEquals("受邀人员会议", accessible.get("subject"));
            assertEquals(2L, accessible.get("participantCount"));
            assertEquals("SCHEDULED", accessible.get("state"));
            assertTrue(attendeeSlots.stream().noneMatch(row -> cancelledRoom.equals(row.get("roomName"))));

            var publicSlot = values(bookings.roomSchedule(outsider, included), "items").stream()
                    .filter(row -> roomName.equals(row.get("roomName"))).findFirst().orElseThrow();
            assertEquals(accessible.get("startsAt"), publicSlot.get("startsAt"));
            assertEquals(accessible.get("endsAt"), publicSlot.get("endsAt"));
            assertNull(publicSlot.get("subject"));
            assertNull(publicSlot.get("meetingId"));
            assertNull(publicSlot.get("participantCount"));
        }
        assertTrue(values(bookings.roomSchedule(employee, day.plusDays(1)), "items").stream()
                .noneMatch(row -> roomName.equals(row.get("roomName"))));
    }

    /** V81、V82 已保存的数据随部署保留，原在线周会回到会前填报、导入及正常开会流程。 */
    @Test
    void formerOnlineWeeklyMeetingUsesStandardMaterials() throws IOException {
        Actor host = grant(organizer, "MEETING_ORGANIZER");
        var body = schedule(roomA, Instant.now().plusSeconds(3600), List.of(employee), List.of());
        body.putAll(Map.of("kind", "WEEKLY", "subject", "历史在线周会",
                "materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION")));
        UUID meeting = bookings.create(host, request(), body);
        bookings.reply(employee, meeting, request(), Map.of("decision", "ACCEPTED"));
        bookings.materials(employee, meeting, request(), Map.of("kind", "REPORT", "text", "已提取的上周汇报"));
        UUID attendeeId = (UUID) attendee(host, meeting, employee).get("id");
        byte[] workbook = workbooks.download(host, meeting, true);
        db.update("UPDATE portal.meeting_booking SET online_weekly_report=true WHERE id=?", meeting);
        db.update("UPDATE portal.meeting_attendee SET weekly_department_id=? WHERE id=?", department, attendeeId);
        db.update("""
                UPDATE portal.meeting_material SET payload=payload || '{"source":"ONLINE_WEEKLY"}'::jsonb
                WHERE attendee_id=? AND kind='REPORT'
                """, attendeeId);
        db.update("INSERT INTO portal.meeting_weekly_department(meeting_id,department_id,name) VALUES (?,?,?)",
                meeting, department, "历史填报部门");
        db.update("INSERT INTO portal.meeting_weekly_excel(meeting_id,department_id,workbook) VALUES (?,?,?)",
                meeting, department, workbook);
        db.update("""
                INSERT INTO portal.meeting_weekly_excel_session(id,meeting_id,department_id,state,base_revision)
                VALUES (?,?,?,'EDITING',1)
                """, request(), meeting, department);

        assertEquals(true, bookings.detail(employee, meeting).get("canSubmitMaterials"));
        assertEquals("MEETING_MATERIALS_PENDING", attendeeTask(employee, "#/meetings?id=" + meeting + "&action=materials").get("state"));
        bookings.materials(employee, meeting, request(), Map.of("kind", "COORDINATION", "rows",
                List.of(ownedCoordination(Map.of("subject", "协调工位", "expected", "确认可用工位")))));
        String file = filledWorkbook(workbook, "", "Excel 导入的本周计划", Map.of("G", employeeLabel(employee)));
        var preview = workbooks.importMaterials(host, meeting, request(), Map.of("file", file));
        assertEquals(List.of(), preview.get("errors"));
        assertEquals(1, workbooks.importMaterials(host, meeting, request(),
                Map.of("file", file, "preview", preview.get("preview"))).get("imported"));

        bookings.start(host, meeting, request());
        assertEquals("IN_PROGRESS", bookings.detail(host, meeting).get("state"));
        var materials = values(attendee(host, meeting, employee), "materials").toString();
        assertTrue(materials.contains("已提取的上周汇报"));
        assertTrue(materials.contains("Excel 导入的本周计划"));
        assertArrayEquals(workbook, (byte[]) db.required("""
                SELECT workbook FROM portal.meeting_weekly_excel WHERE meeting_id=? AND department_id=?
                """, meeting, department).get("workbook"));
    }

    @Test
    void refusalReleasesEmployeeAndUrgentNeverOverridesRoom() {
        Instant starts = Instant.now().plusSeconds(1800);
        UUID first = bookings.create(organizer, request(), meeting(roomA, starts, employee));
        assertEquals("MEETING_PERSON_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.create(outsider, request(), meeting(roomB, starts, employee))).code);
        assertEquals("MEETING_ROOM_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.create(outsider, request(), meeting(roomA, starts, employee))).code);
        assertEquals(400, assertThrows(ApiFault.class,
                () -> bookings.reply(employee, first, request(), Map.of("decision", "DECLINED"))).status);
        bookings.reply(employee, first, request(), Map.of("decision", "DECLINED", "reason", "此前已有安排"));
        assertFalse(hasPending(employee, first));
        UUID second = bookings.create(outsider, request(), meeting(roomB, starts, employee));
        assertEquals("MEETING_PERSON_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.reply(employee, first, request(), Map.of("decision", "ACCEPTED"))).code);
        assertEquals(403, assertThrows(ApiFault.class,
                () -> bookings.create(outsider, request(), urgent(roomA, starts, employee))).status);
        Actor authorized = grant(outsider, "MEETING_URGENT");
        assertEquals("MEETING_ROOM_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.create(authorized, request(), urgent(roomA, starts, employee))).code);
        UUID roomC = bookings.saveRoom(admin, null, request(), Map.of("name", "隔离会议室 C " + request()));
        UUID urgent = bookings.create(authorized, request(), urgent(roomC, starts, employee));
        assertTrue(hasPending(employee, urgent));
        bookings.cancel(authorized, second, request(), Map.of("reason", "临时取消"));
        assertFalse(hasPending(employee, second));
        assertTrue(values(portal.inbox(employee, Map.of("pageSize", "100")), "items").stream()
                .anyMatch(message -> Objects.toString(message.get("content"), "").contains("临时取消")));
        assertEquals("CANCELLED", bookings.detail(employee, second).get("state"));
    }

    @Test
    void meetingChangesPreserveResponsesAndMaterials() {
        Instant starts = Instant.now().plusSeconds(7200);
        var body = meeting(roomA, starts, employee);
        body.put("collectMaterials", true);
        body.put("materialUserIds", List.of(employee.userId().toString()));
        UUID id = bookings.create(organizer, request(), body);
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        Object repliedAt = db.one("SELECT replied_at FROM portal.meeting_attendee WHERE meeting_id=? AND user_id=?",
                id, employee.userId()).get("replied_at");
        bookings.materials(employee, id, request(), Map.of("topics", "测试议题"));
        bookings.change(organizer, id, request(), 1, schedule(roomB, starts, List.of(employee), List.of(employee)));
        assertEquals("ACCEPTED", attendee(organizer, id, employee).get("reply"));
        assertFalse(hasPending(employee, id));
        bookings.change(organizer, id, request(), 2, schedule(roomB, starts.plusSeconds(3600),
                List.of(employee, outsider), List.of(employee)));
        assertEquals("ACCEPTED", attendee(organizer, id, employee).get("reply"));
        assertEquals(repliedAt, db.one("SELECT replied_at FROM portal.meeting_attendee WHERE meeting_id=? AND user_id=?",
                id, employee.userId()).get("replied_at"));
        assertFalse(hasPending(employee, id));
        assertTrue(hasPending(outsider, id));
        assertEquals("测试议题", attendee(organizer, id, employee).get("topics"));
        assertFalse(attendee(outsider, id, employee).containsKey("topics"));
        bookings.change(organizer, id, request(), 3, schedule(roomB, starts.plusSeconds(3600),
                List.of(employee), List.of(employee)));
        assertFalse(hasPending(outsider, id));
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.detail(outsider, id)).status);

        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        assertEquals("AWAITING_MINUTES", bookings.detail(employee, id).get("state"));
        assertEquals("ACCEPTED", attendee(organizer, id, employee).get("reply"));
        assertFalse(hasPending(employee, id));
        var history = values(portal.tasks(employee, Map.of("category", "COMPLETED")), "items");
        assertTrue(history.stream().anyMatch(row -> ("#/meetings?id=" + id).equals(row.get("entry"))
                && "ACCEPTED".equals(row.get("state")) && row.get("completedAt") != null));
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.materials(employee, id, request(), Map.of("topics", "迟交"))).status);
    }

    @Test
    void rescheduleKeepsDeclineAndReinvitingKeepsPreviousReply() {
        Instant starts = Instant.now().plusSeconds(10800);
        UUID id = bookings.create(organizer, request(), meeting(roomA, starts, employee));
        bookings.reply(employee, id, request(), Map.of("decision", "DECLINED", "reason", "已有安排"));
        Object repliedAt = db.one("SELECT replied_at FROM portal.meeting_attendee WHERE meeting_id=? AND user_id=?",
                id, employee.userId()).get("replied_at");
        bookings.create(outsider, request(), meeting(roomB, starts.plusSeconds(3600), employee));
        bookings.change(organizer, id, request(), 1, schedule(roomA, starts.plusSeconds(3600),
                List.of(employee), List.of()));
        assertEquals("DECLINED", attendee(organizer, id, employee).get("reply"));
        assertEquals("已有安排", attendee(organizer, id, employee).get("declineReason"));
        assertEquals(repliedAt, db.one("SELECT replied_at FROM portal.meeting_attendee WHERE meeting_id=? AND user_id=?",
                id, employee.userId()).get("replied_at"));
        assertFalse(hasPending(employee, id));

        bookings.change(organizer, id, request(), 2, schedule(roomA, starts.plusSeconds(7200),
                List.of(outsider), List.of()));
        bookings.change(organizer, id, request(), 3, schedule(roomA, starts.plusSeconds(7200),
                List.of(employee, outsider), List.of()));
        assertEquals("DECLINED", attendee(organizer, id, employee).get("reply"));
        assertEquals("PENDING", attendee(organizer, id, outsider).get("reply"));
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        assertEquals("ACCEPTED", attendee(organizer, id, employee).get("reply"));
    }

    @Test
    void weeklyManagerAndOutsideAssigneeFollowDifferentPermissions() {
        Instant starts = Instant.now().plusSeconds(10800);
        var body = meeting(roomA, starts, employee);
        body.put("kind", "WEEKLY");
        assertEquals(403, assertThrows(ApiFault.class, () -> bookings.create(organizer, request(), body)).status);
        Actor weekly = grant(organizer, "MEETING_ORGANIZER");
        assertFalse(weekly.actions().contains("PLATFORM.MEETING_URGENT"));
        db.update("UPDATE iam.company_duty SET valid_until=CURRENT_TIMESTAMP WHERE duty_code='GENERAL_MANAGER' AND valid_until IS NULL");
        Actor general = person();
        db.update("""
                INSERT INTO iam.company_duty(id,duty_code,user_id,valid_from,changed_by,change_reason)
                VALUES (?,'GENERAL_MANAGER',?,CURRENT_TIMESTAMP,?,'会议验收')
                """, request(), general.userId(), admin.userId());
        db.update("""
                INSERT INTO iam.department_manager(id,department_id,user_id,duty_type,valid_from,change_reason,changed_by)
                VALUES (?,?,?,'DEPARTMENT_MANAGER',CURRENT_TIMESTAMP,'会议验收',?)
                """, request(), department, employee.userId(), admin.userId());
        UUID id = bookings.create(weekly, request(), body);
        db.update("UPDATE portal.meeting_booking SET share_all=NULL WHERE id=?", id);
        bookings.reply(employee, id, request(), Map.of("decision", "DECLINED", "reason", "出差"));
        assertTrue(bookings.detail(employee, id).get("canSubmitMaterials").equals(true));
        bookings.materials(employee, id, request(), Map.of("report", "部门汇报"));
        assertEquals("部门汇报", attendee(general, id, employee).get("report"));
        bookings.start(weekly, id, request());
        bookings.end(weekly, id, request());
        var minutes = (Map<?, ?>) bookings.detail(weekly, id).get("minutes");
        assertTrue(minutes.get("materialsText").toString().contains("部门汇报"));
        assertNull(bookings.detail(employee, id).get("minutes"));
        var task = Map.of("content", "落实决议", "assigneeId", outsider.userId().toString(),
                "dueAt", Instant.now().minusSeconds(60).toString());
        followUp.saveMinutes(weekly, id, request(), 3, Sql.map("materialsText", minutes.get("materialsText"),
                "decisions", "周会决议", "items", List.of(task), "publish", false));
        assertEquals(outsider.user().get("name"),
                values((Map<String, Object>) bookings.detail(general, id).get("minutes"), "items").getFirst().get("assigneeName"));
        followUp.saveMinutes(weekly, id, request(), 4, Sql.map("materialsText", minutes.get("materialsText"),
                "decisions", "周会决议", "items", List.of(task), "publish", true));
        assertNotNull(bookings.detail(employee, id).get("minutes"));
        assertEquals(false, values(bookings.detail(employee, id), "items").getFirst().get("canOpen"));
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.detail(outsider, id)).status);
        UUID item = (UUID) values(bookings.detail(weekly, id), "items").getFirst().get("id");
        assertEquals(true, followUp.item(outsider, item).get("overdue"));
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.item(employee, item)).status);
        assertEquals(409, assertThrows(ApiFault.class, () -> followUp.close(weekly, id, request())).status);
        followUp.feedback(outsider, item, request(), Map.of("feedback", "初次结果"));
        followUp.review(weekly, item, request(), Map.of("decision", "RETURNED", "reason", "请补证据"));
        assertEquals(true, followUp.item(outsider, item).get("overdue"));
        followUp.feedback(outsider, item, request(), Map.of("feedback", "补充结果"));
        followUp.review(weekly, item, request(), Map.of("decision", "CONFIRMED"));
        followUp.close(weekly, id, request());
        assertEquals("CLOSED", bookings.detail(general, id).get("state"));
        assertEquals(4, values(followUp.item(outsider, item), "history").size());
        assertTrue(values(portal.tasks(outsider, Map.of("category", "COMPLETED")), "items").stream()
                .anyMatch(row -> item.equals(row.get("id"))));
    }

    @Test
    void delayedStartClosesPendingTasksAndOrdinaryMeetingRequiresMinutes() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("materialTypes", List.of("REPORT", "COORDINATION"));
        UUID id = bookings.create(organizer, request(), body);
        // 只调整预约时刻以模拟推迟，状态变化和实际时间仍由业务接口写入。
        db.update("UPDATE portal.meeting_booking SET starts_at=clock_timestamp()-interval '1 minute' WHERE id=?", id);
        assertEquals("SCHEDULED", bookings.detail(employee, id).get("state"));
        assertTrue(hasPending(employee, id));
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.start(employee, id, request())).status);
        assertEquals(409, assertThrows(ApiFault.class, () -> bookings.end(organizer, id, request())).status);
        bookings.start(organizer, id, request());
        assertEquals("IN_PROGRESS", bookings.detail(employee, id).get("state"));
        assertFalse(hasPending(employee, id));
        assertEquals(1, values(portal.tasks(employee, Map.of("category", "COMPLETED")), "items").stream()
                .filter(row -> row.get("entry").toString().contains(id.toString())).count());
        assertEquals(1, db.count("SELECT count(*) FROM portal.meeting_message WHERE meeting_id=? AND kind='MEETING_STARTED'", id));
        assertEquals(409, assertThrows(ApiFault.class, () -> bookings.start(organizer, id, request())).status);
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"))).status);
        bookings.end(organizer, id, request());
        assertEquals("AWAITING_MINUTES", bookings.detail(organizer, id).get("state"));
        assertTrue(hasPending(organizer, id));
        assertEquals(400, assertThrows(ApiFault.class,
                () -> followUp.saveMinutes(organizer, id, request(), 3, Map.of("publish", true, "decisions", " "))).status);
        followUp.saveMinutes(organizer, id, request(), 3, Map.of("publish", true, "decisions", "会议已达成共识"));
        assertEquals("CLOSED", bookings.detail(employee, id).get("state"));
        assertNotNull(bookings.detail(employee, id).get("minutes"));
        assertFalse(hasPending(organizer, id));
    }

    @Test
    void earlyStartChecksRoomAndPeopleAndExpiredReservationCanBeRescheduled() {
        Instant start = Instant.now().plusSeconds(3600);
        UUID occupied = bookings.create(outsider, request(), meeting(roomA, start, employee));
        UUID sameRoom = bookings.create(organizer, request(), meeting(roomA, start.plusSeconds(1800), employee));
        UUID differentRoom = bookings.create(organizer, request(), meeting(roomB, start.plusSeconds(3600), employee));
        db.update("UPDATE portal.meeting_booking SET starts_at=clock_timestamp()-interval '1 minute' WHERE id=?", occupied);
        assertEquals("MEETING_ROOM_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.start(organizer, sameRoom, request())).code);
        assertEquals("MEETING_PERSON_CONFLICT", assertThrows(ApiFault.class,
                () -> bookings.start(organizer, differentRoom, request())).code);
        assertEquals("SCHEDULED", bookings.detail(organizer, sameRoom).get("state"));
        db.update("UPDATE portal.meeting_booking SET starts_at=clock_timestamp()-interval '2 hours',ends_at=clock_timestamp()-interval '1 hour' WHERE id=?", sameRoom);
        assertEquals(409, assertThrows(ApiFault.class, () -> bookings.start(organizer, sameRoom, request())).status);
        bookings.change(organizer, sameRoom, request(), 1,
                schedule(roomA, start.plusSeconds(7200), List.of(employee), List.of()));
        bookings.cancel(outsider, occupied, request(), Map.of("reason", "结束隔离占用"));
        bookings.cancel(organizer, differentRoom, request(), Map.of("reason", "结束隔离占用"));
        bookings.start(organizer, sameRoom, request());
        assertEquals("IN_PROGRESS", bookings.detail(organizer, sameRoom).get("state"));
    }

    @Test
    void meetingNotesAndSummaryTablesAreFilteredOnTheServer() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("attendeeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
        body.put("materialTypes", List.of("COORDINATION"));
        UUID id = bookings.create(organizer, request(), body);
        db.update("UPDATE portal.meeting_booking SET share_all=NULL,material_types='{TOPICS,COORDINATION}' WHERE id=?", id);
        var material = Map.of("subject", "待讨论事项", "expected", "明确要求");
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED", "materials", List.of(
                Map.of("kind", "TOPICS", "rows", List.of(material)),
                Map.of("kind", "COORDINATION", "rows", List.of(ownedCoordination(material))))));
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.saveLiveNotes(organizer, id, Map.of("notes", "还没开始"))).status);
        bookings.start(organizer, id, request());
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.saveLiveNotes(employee, id, Map.of("notes", "未授权"))).status);
        bookings.saveLiveNotes(organizer, id, Map.of("notes", "现场笔记"));
        assertEquals("现场笔记", bookings.detail(organizer, id).get("liveNotes"));
        assertFalse(bookings.detail(employee, id).containsKey("liveNotes"));
        bookings.end(organizer, id, request());
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.saveLiveNotes(organizer, id, Map.of("notes", "已结束"))).status);
        assertEquals("现场笔记", ((Map<?, ?>) bookings.detail(organizer, id).get("minutes")).get("notes"));
        assertNull(bookings.detail(employee, id).get("minutes"));
        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveMinutes(organizer, id, request(), 3,
                Map.of("publish", true, "decisions", "同意", "noteReaderIds", List.of(admin.userId().toString())))).status);
        followUp.saveMinutes(organizer, id, request(), 3, Map.of("publish", true, "decisions", "同意",
                "notes", "已整理记录", "noteReaderIds", List.of(employee.userId().toString()), "shareTopics", true));
        var reader = (Map<?, ?>) bookings.detail(employee, id).get("minutes");
        var other = (Map<?, ?>) bookings.detail(outsider, id).get("minutes");
        var owner = (Map<?, ?>) bookings.detail(organizer, id).get("minutes");
        assertEquals("已整理记录", reader.get("notes"));
        assertFalse(other.containsKey("notes"));
        assertFalse(reader.containsKey("noteReaderIds"));
        assertEquals(List.of("TOPICS"), other.get("summaryTypes"));
        assertEquals(1, ((List<?>) other.get("materialTables")).size());
        assertEquals(2, ((List<?>) owner.get("materialTables")).size());
    }

    @Test
    void requestedWeeklyPlanAndLiveDecisionCarryThroughToMinutes() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("materialTypes", List.of("WEEKLY_PLAN"));
        UUID id = bookings.create(organizer, request(), body);
        assertTrue(hasPending(employee, id));
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        assertTrue(hasPending(employee, id));
        bookings.materials(employee, id, request(), Map.of("kind", "WEEKLY_PLAN", "text", "1. 完成排期"));
        assertFalse(hasPending(employee, id));
        assertEquals("WEEKLY_PLAN", values(attendee(organizer, id, employee), "materials").getFirst().get("kind"));
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.saveLiveDecisions(organizer, id, Map.of("decisions", "尚未开始"))).status);
        bookings.start(organizer, id, request());
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.saveLiveDecisions(employee, id, Map.of("decisions", "受邀员工不能编辑"))).status);
        bookings.saveLiveDecisions(organizer, id, Map.of("decisions", "1. 确认排期"));
        assertEquals("1. 确认排期", bookings.detail(organizer, id).get("liveDecisions"));
        assertFalse(bookings.detail(employee, id).containsKey("liveDecisions"));
        bookings.end(organizer, id, request());
        var draft = (Map<?, ?>) bookings.detail(organizer, id).get("minutes");
        assertEquals("1. 确认排期", draft.get("decisions"));
        assertTrue(draft.get("materialsText").toString().contains("本周计划 1. 完成排期"));
        followUp.saveMinutes(organizer, id, request(), 3, Map.of("publish", true, "decisions", draft.get("decisions")));
        assertEquals("1. 确认排期", ((Map<?, ?>) bookings.detail(employee, id).get("minutes")).get("decisions"));
    }

    @Test
    void reportSharingControlsBothAuthorReportsAndTheMinutesSummary() {
        for (boolean share : List.of(false, true)) {
            var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
            body.put("attendeeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
            body.put("materialTypes", List.of("REPORT"));
            UUID id = bookings.create(organizer, request(), body);
            db.update("UPDATE portal.meeting_booking SET share_all=NULL,material_types='{REPORT,TOPICS}' WHERE id=?", id);
            bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED", "materials", List.of(
                    Map.of("kind", "REPORT", "html", "<strong>工作汇报正文</strong>", "text", "工作汇报正文"),
                    Map.of("kind", "TOPICS", "rows", List.of(Map.of("subject", "私人议题", "expected", "协调"))))));
            bookings.start(organizer, id, request());
            bookings.end(organizer, id, request());
            assertFalse(attendee(outsider, id, employee).containsKey("materials"));
            followUp.saveMinutes(organizer, id, request(), 3, Map.of("publish", true, "decisions", "同意",
                    "materialsText", "汇报汇总", "shareReports", share));
            var reader = (Map<?, ?>) bookings.detail(outsider, id).get("minutes");
            var other = attendee(outsider, id, employee);
            assertEquals(share, reader.containsKey("materialsText"));
            assertEquals(share, other.containsKey("materials"));
            if (share) assertEquals(List.of("REPORT"), values(other, "materials").stream().map(m -> m.get("kind")).toList());
            assertEquals(2, values(attendee(employee, id, employee), "materials").size());
            assertEquals("汇报汇总", ((Map<?, ?>) bookings.detail(organizer, id).get("minutes")).get("materialsText"));
        }
    }

    @Test
    void shareAllIsSetAtBookingAndAppliesToReadingOnly() {
        Actor secondAttendee = person();
        for (boolean share : List.of(false, true)) {
            var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
            body.put("attendeeIds", List.of(employee.userId().toString(), secondAttendee.userId().toString()));
            body.put("materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION"));
            body.put("trackFollowUp", true);
            if (share) body.put("shareAll", true);
            UUID id = bookings.create(organizer, request(), body);
            assertEquals(share, bookings.detail(secondAttendee, id).get("shareAll"));
            Map<String, String> material = Map.of("subject", "会前事项", "expected", "协调");
            bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED", "materials", List.of(
                    Map.of("kind", "REPORT", "html", "<strong>会前汇报</strong>", "text", "会前汇报"),
                    Map.of("kind", "COORDINATION", "rows", List.of(ownedCoordination(material))))));
            var submitted = attendee(secondAttendee, id, employee);
            assertEquals(share, submitted.containsKey("materials"));
            assertEquals(share, submitted.containsKey("reply"));
            assertEquals(404, assertThrows(ApiFault.class, () -> bookings.detail(outsider, id)).status);
            bookings.start(organizer, id, request());
            bookings.saveLiveNotes(organizer, id, Map.of("notes", "会中记录"));
            assertEquals(share, bookings.detail(secondAttendee, id).containsKey("liveNotes"));
            assertEquals(false, bookings.detail(secondAttendee, id).get("canEnd"));
            bookings.end(organizer, id, request());
            assertEquals(share, bookings.detail(secondAttendee, id).get("minutes") != null);
            var task = Map.of("content", "落实决议", "assigneeId", outsider.userId().toString(),
                    "dueAt", Instant.now().plusSeconds(3600).toString());
            followUp.saveMinutes(organizer, id, request(), 3, Map.of("decisions", "通过", "publish", true,
                    "notes", "完整记录", "materialsText", "汇报汇总", "items", List.of(task)));
            var detail = bookings.detail(secondAttendee, id);
            var minutes = (Map<?, ?>) detail.get("minutes");
            assertEquals("通过", minutes.get("decisions"));
            assertEquals(share, minutes.containsKey("notes"));
            assertEquals(share, minutes.containsKey("materialsText"));
            assertEquals(share ? 1 : 0, ((List<?>) minutes.get("materialTables")).size());
            assertEquals(share ? 1 : 0, values(detail, "items").size());
            UUID item = (UUID) values(bookings.detail(organizer, id), "items").getFirst().get("id");
            followUp.feedback(outsider, item, request(), Map.of("feedback", "已落实"));
            if (share) {
                var feedback = followUp.item(secondAttendee, item);
                assertEquals(false, feedback.get("canSubmit"));
                assertEquals(false, feedback.get("canReview"));
                assertEquals("已落实", values(feedback, "history").getFirst().get("text"));
            } else {
                assertEquals(404, assertThrows(ApiFault.class, () -> followUp.item(secondAttendee, item)).status);
            }
        }
    }

    @Test
    void attendeeKeepsOneTaskFromInvitationThroughMultipleFeedbackItems() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION"));
        body.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), body);
        String entry = "#/meetings?id=" + id;
        var row = attendeeTask(employee, entry + "&action=reply");
        var taskId = row.get("id");
        assertEquals("MEETING_REPLY_PENDING", row.get("state"));
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED",
                "materials", List.of(Map.of("kind", "REPORT", "html", "汇报", "text", "汇报"))));
        assertEquals("MEETING_MATERIALS_PENDING", attendeeTask(employee, entry + "&action=materials").get("state"));
        bookings.start(organizer, id, request());
        assertEquals("MATERIAL_EXPIRED", attendeeTask(employee, entry).get("state"));
        bookings.end(organizer, id, request());
        var first = Map.of("content", "第一项", "assigneeId", employee.userId().toString(),
                "dueAt", Instant.now().minusSeconds(60).toString());
        var second = Map.of("content", "第二项", "assigneeId", employee.userId().toString(),
                "dueAt", Instant.now().plusSeconds(3600).toString());
        followUp.saveMinutes(organizer, id, request(), 3, Map.of("decisions", "通过", "publish", true,
                "items", List.of(first, second)));
        var details = values(bookings.detail(employee, id), "items");
        UUID firstItem = (UUID) details.stream().filter(item -> "第一项".equals(item.get("content")))
                .findFirst().orElseThrow().get("id");
        UUID secondItem = (UUID) details.stream().filter(item -> "第二项".equals(item.get("content")))
                .findFirst().orElseThrow().get("id");
        // 首页直达最早到期的一项，提交后同一条待办改为指向下一项。
        String firstEntry = "#/meetings?item=" + firstItem;
        assertEquals(taskId, attendeeTask(employee, firstEntry).get("id"));
        assertEquals("OVERDUE", attendeeTask(employee, firstEntry).get("state"));
        assertTrue(values(portal.tasks(employee, Map.of("category", "RECENT")), "items").stream()
                .anyMatch(task -> taskId.equals(task.get("id")) && firstEntry.equals(task.get("entry"))));
        followUp.feedback(employee, firstItem, request(), Map.of("feedback", "已完成"));
        assertEquals(taskId, attendeeTask(employee, "#/meetings?item=" + secondItem).get("id"));
        followUp.feedback(employee, secondItem, request(), Map.of("feedback", "已完成"));
        var completed = attendeeTask(employee, entry + "&action=follow-up");
        assertEquals("MEETING_FEEDBACK_DONE", completed.get("state"));
        assertEquals("COMPLETED", completed.get("category"));
        assertEquals(taskId, completed.get("id"));
        assertTrue(values(portal.tasks(employee, Map.of()), "items").stream()
                .noneMatch(task -> details.stream().anyMatch(item -> item.get("id").equals(task.get("id")))));
        followUp.review(organizer, firstItem, request(),
                Map.of("decision", "RETURNED", "reason", "继续补充"));
        assertEquals("HANDLING", attendeeTask(employee, firstEntry).get("category"));
        assertEquals(taskId, attendeeTask(employee, firstEntry).get("id"));
    }

    /** 覆盖表格冲突、按人确认阅读与从会中结论分派会后反馈。 */
    @Test
    void companyCoordinationAcceptsEmployeesAcrossDepartments() throws IOException {
        UUID company = (UUID) db.required("SELECT id FROM iam.department WHERE code='ROOT'").get("id");
        UUID otherDepartment = (UUID) db.required("SELECT id FROM iam.department WHERE code='PD'").get("id");
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?", otherDepartment, outsider.userId());
        String keyword = outsider.user().get("employeeNo").toString();
        assertTrue(values(bookings.people(employee, Map.of("departmentId", company.toString(), "keyword", keyword)), "items").isEmpty());
        assertEquals(outsider.userId(), values(bookings.people(employee, Map.of("departmentId", company.toString(),
                "scope", "COORDINATION", "keyword", keyword)), "items").getFirst().get("id"));
        assertTrue(values(bookings.people(employee, Map.of("departmentId", department.toString(),
                "scope", "COORDINATION", "keyword", keyword)), "items").isEmpty());

        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        UUID id = bookings.create(organizer, request(), booking);
        var item = ownedCoordination(Map.of("subject", "跨部门协调", "expected", "完成"));
        item.put("personId", outsider.userId().toString());
        var body = Map.<String, Object>of("kind", "COORDINATION", "rows", List.of(item));
        assertEquals(400, assertThrows(ApiFault.class, () -> bookings.materials(employee, id, request(), body)).status);
        item.put("category", "COMPANY");
        item.put("departmentId", company.toString());
        bookings.materials(employee, id, request(), body);
        var material = values(attendee(organizer, id, employee), "materials").getFirst();
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        String key = material.get("attendeeId") + ":0";
        var change = Sql.map("key", key, "conclusion", "调整配合部门", "departmentId", otherDepartment.toString(),
                "assigneeId", employee.userId().toString());
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.saveCoordination(employee, id, request(), change)).status);
        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), change)).status);
        assertTrue(values(bookings.detail(organizer, id), "coordinationResults").isEmpty());
        change.put("assigneeId", outsider.userId().toString());
        followUp.saveCoordination(organizer, id, request(), change);

        // 旧客户端省略部门时仍按最近改派的部门校验与保存。
        change.remove("departmentId");
        change.put("assigneeId", employee.userId().toString());
        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), change)).status);
        change.put("assigneeId", outsider.userId().toString());
        followUp.saveCoordination(organizer, id, request(), change);
        var details = bookings.detail(organizer, id);
        var result = values(details, "coordinationResults").getFirst();
        String departmentName = db.required("SELECT name FROM iam.department WHERE id=?", otherDepartment).get("name").toString();
        assertEquals(otherDepartment.toString(), result.get("departmentId"));
        assertEquals(departmentName, result.get("department"));
        assertEquals(outsider.userId().toString(), result.get("assigneeId"));
        followUp.saveMinutes(organizer, id, request(), ((Number) details.get("rowVersion")).intValue(), Map.of("publish", true));
        change.put("conclusion", "发布后更正");
        followUp.saveCoordination(organizer, id, request(), change);
        var corrected = bookings.detail(organizer, id);
        assertEquals("CLOSED", corrected.get("state"));
        assertEquals("发布后更正", values(corrected, "coordinationResults").getFirst().get("conclusion"));
        try (var zip = new ZipInputStream(new ByteArrayInputStream(workbooks.download(organizer, id, false)))) {
            boolean hasDepartment = false;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (entry.getName().startsWith("xl/worksheets/"))
                    hasDepartment |= new String(zip.readAllBytes(), StandardCharsets.UTF_8).contains(departmentName);
            }
            assertTrue(hasDepartment);
        }
    }

    /** 全公司配合可独立记入材料；发布和会后补录均只为商定的办理人分派待办。 */
    @Test
    void companyWideRecordOnlyAssignsNamedPeople() throws IOException {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        booking.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), booking);
        var company = values(bookings.options(employee), "departments").stream()
                .filter(unit -> Boolean.TRUE.equals(unit.get("companyWideEligible"))).findFirst().orElseThrow();
        var row = Sql.map("subject", "统一执行规程", "expected", "使用新版规程", "category", "DEPARTMENT",
                "departmentId", department.toString(), "companyWide", true);
        var body = Map.<String, Object>of("kind", "COORDINATION", "rows", List.of(row));
        assertEquals(400, assertThrows(ApiFault.class, () -> bookings.materials(employee, id, request(), body)).status);
        row.put("departmentId", company.get("id").toString());
        row.put("personId", employee.userId().toString());
        assertEquals(400, assertThrows(ApiFault.class, () -> bookings.materials(employee, id, request(), body)).status);
        row.remove("personId");
        bookings.materials(employee, id, request(), body);
        var material = values(attendee(organizer, id, employee), "materials").getFirst();
        var stored = Crypto.JSON.valueToTree(material.get("data")).path("rows").get(0);
        assertTrue(stored.path("companyWide").asBoolean());
        assertFalse(stored.hasNonNull("assigneeId"));
        String key = material.get("attendeeId") + ":0";
        bookings.start(organizer, id, request());
        var edit = Sql.map("key", key, "conclusion", "统一使用新版规程");
        followUp.saveCoordination(organizer, id, request(), edit);
        edit.put("followUp", true);
        edit.put("dueAt", Instant.now().plusSeconds(86400).toString());
        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), edit)).status);

        // 会中另补一条已商定人选的事项，用同一次发布核实有、无办理人的两条记录。
        var add = Sql.map("subject", "汇总问题", "expected", "汇总完成", "category", "COMPANY",
                "companyWide", true, "departmentIds", List.of(company.get("id").toString()),
                "reportingDepartmentId", department.toString(), "reporterId", employee.userId().toString(),
                "conclusion", "提交汇总清单", "assigneeIds", List.of(outsider.userId().toString()),
                "followUp", true, "dueAt", edit.get("dueAt"));
        followUp.saveCoordination(organizer, id, request(), add);
        bookings.end(organizer, id, request());
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true));
        var groups = values(bookings.detail(organizer, id), "items");
        assertEquals(1, groups.size());
        assertEquals(List.of(outsider.userId()), values(groups.getFirst(), "trackers").stream()
                .map(person -> person.get("assigneeId")).toList());

        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), edit)).status);
        edit.put("assigneeIds", List.of(outsider.userId().toString()));
        followUp.saveCoordination(organizer, id, request(), edit);
        var detail = bookings.detail(organizer, id);
        assertTrue(values(detail, "coordinationResults").stream().allMatch(result -> Boolean.TRUE.equals(result.get("companyWide"))));
        assertEquals(2, values(detail, "items").size());
        for (var group : values(detail, "items")) {
            assertEquals(List.of(outsider.userId()), values(group, "trackers").stream().map(person -> person.get("assigneeId")).toList());
        }
        try (var zip = new ZipInputStream(new ByteArrayInputStream(workbooks.download(organizer, id, false)))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    assertTrue(new String(zip.readAllBytes(), StandardCharsets.UTF_8)
                            .contains("全公司配合（办理人：" + outsider.user().get("name") + "）"));
                    return;
                }
            }
            fail("缺少会议汇总工作表");
        }
    }

    @Test
    void organizerCanAmendCoordinationFieldsAndTrackingThroughoutMeeting() throws IOException {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        booking.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), booking);
        bookings.materials(employee, id, request(), Map.of("kind", "COORDINATION", "rows",
                List.of(ownedCoordination(Map.of("subject", "初稿", "expected", "原标准")))));
        String key = values(attendee(organizer, id, employee), "materials").getFirst().get("attendeeId") + ":0";
        var edit = Sql.map("key", key, "category", "COMPANY", "subject", "核对样品", "support", "提供清单",
                "expected", "完成签收", "reporterId", outsider.userId().toString(), "reportingDepartmentId", department.toString(),
                "assigneeId", employee.userId().toString(), "conclusion", "执行");
        assertEquals(409, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), edit)).status);
        bookings.start(organizer, id, request());
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.saveCoordination(employee, id, request(), edit)).status);
        followUp.saveCoordination(organizer, id, request(), edit);
        var result = values(bookings.detail(organizer, id), "coordinationResults").getFirst();
        for (String field : List.of("category", "subject", "support", "expected", "reporterId", "reportingDepartmentId"))
            assertEquals(edit.get(field), result.get(field));
        bookings.end(organizer, id, request());
        edit.put("support", "");
        followUp.saveCoordination(organizer, id, request(), edit);
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true));
        edit.put("followUp", true);
        edit.put("dueAt", "2026-12-02T09:00:00Z");
        followUp.saveCoordination(organizer, id, request(), edit);
        var group = values(bookings.detail(organizer, id), "items").getFirst();
        assertEquals(2, values(group, "trackers").size());
        Actor replacement = person();
        edit.put("reporterId", replacement.userId().toString());
        edit.put("subject", "最终核对");
        followUp.saveCoordination(organizer, id, request(), edit);
        group = values(bookings.detail(organizer, id), "items").getFirst();
        assertEquals("最终核对\n执行", group.get("content"));
        assertEquals(Set.of(employee.userId(), replacement.userId()), new HashSet<>(
                values(group, "trackers").stream().map(row -> row.get("assigneeId")).toList()));
        try (var zip = new ZipInputStream(new ByteArrayInputStream(workbooks.download(organizer, id, false)))) {
            boolean exported = false;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (!entry.getName().equals("xl/worksheets/sheet1.xml")) continue;
                String sheet = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                exported = sheet.contains("最终核对") && sheet.contains("完成签收") && sheet.contains("需公司协调")
                        && sheet.contains(replacement.user().get("employeeNo").toString());
            }
            assertTrue(exported);
        }
        edit.put("followUp", false);
        followUp.saveCoordination(organizer, id, request(), edit);
        assertTrue(values(bookings.detail(organizer, id), "items").isEmpty());
    }

    /** 补录无需员工预先交表，同一行在发布后仍可更正。 */
    @Test
    void organizerAddsCoordinationDuringAndAfterMeeting() throws IOException {
        UUID id = bookings.create(organizer, request(), meeting(roomA, Instant.now().plusSeconds(3600), employee));
        var add = Sql.map("category", "COMPANY", "subject", "现场新增", "expected", "确认",
                "reportingDepartmentId", department.toString(), "departmentIds", List.of(department.toString()),
                "assigneeIds", List.of(employee.userId().toString()));
        assertEquals(409, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), add)).status);
        bookings.start(organizer, id, request());
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.saveCoordination(employee, id, request(), add)).status);
        followUp.saveCoordination(organizer, id, request(), add);
        var first = values(bookings.detail(organizer, id), "coordinationResults").getFirst();
        bookings.end(organizer, id, request());
        add.put("category", "DEPARTMENT");
        add.put("subject", "会后新增");
        followUp.saveCoordination(organizer, id, request(), add);
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true));
        add.put("subject", "发布后新增");
        followUp.saveCoordination(organizer, id, request(), add);
        followUp.saveCoordination(organizer, id, request(), Map.of("key", first.get("key"), "subject", "现场更正"));
        var detail = bookings.detail(organizer, id);
        assertEquals(List.of("现场更正", "会后新增", "发布后新增"), values(detail, "coordinationResults").stream()
                .map(row -> row.get("subject")).toList());
        var minutes = Crypto.JSON.valueToTree(detail.get("minutes"));
        assertEquals(3, minutes.path("materialTables").size());
        try (var zip = new ZipInputStream(new ByteArrayInputStream(workbooks.download(organizer, id, false)))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                if (entry.getName().equals("xl/worksheets/sheet1.xml")) {
                    assertTrue(new String(zip.readAllBytes(), StandardCharsets.UTF_8).contains("发布后新增"));
                    return;
                }
            }
            fail("缺少会议汇总工作表");
        }
    }

    /** 按表格顺序生成底稿；手工修改、清空和发布后的正文均以保存值为准。 */
    @Test
    void decisionDraftFollowsCoordinationUntilEdited() {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        UUID id = bookings.create(organizer, request(), booking);
        bookings.materials(employee, id, request(), Map.of("kind", "COORDINATION", "rows",
                List.of(ownedCoordination(Map.of("subject", "设备调研", "expected", "确认")))));
        var material = values(attendee(organizer, id, employee), "materials").getFirst();
        String key = material.get("attendeeId") + ":0";
        bookings.start(organizer, id, request());
        followUp.saveCoordination(organizer, id, request(), Map.of("key", key, "category", "DEPARTMENT", "conclusion", "现场调研"));
        var add = Sql.map("category", "COMPANY", "subject", "费用审核", "expected", "确认", "conclusion", "提交申请",
                "reportingDepartmentId", department.toString(), "departmentIds", List.of(department.toString()),
                "assigneeIds", List.of(employee.userId().toString(), organizer.userId().toString()));
        followUp.saveCoordination(organizer, id, request(), add);
        add.remove("conclusion");
        add.put("subject", "空结论");
        followUp.saveCoordination(organizer, id, request(), add);
        var live = bookings.detail(organizer, id).get("liveDecisions").toString();
        assertTrue(live.startsWith("1. 费用审核"));
        assertTrue(live.contains("会议结论：提交申请\n\n2. 设备调研"));
        assertFalse(live.contains("空结论"));
        var source = Crypto.JSON.valueToTree(material.get("data"));
        assertTrue(live.contains("填报人：" + source.path("author").path("department").asText() + " · " + source.path("author").path("name").asText()));
        assertTrue(live.contains("责任人：" + employee.user().get("name") + "、" + organizer.user().get("name")));
        bookings.saveLiveDecisions(organizer, id, Map.of("decisions", "手工修订"));
        bookings.end(organizer, id, request());
        var detail = bookings.detail(organizer, id);
        assertEquals("手工修订", Crypto.JSON.valueToTree(detail.get("minutes")).path("decisions").asText());
        followUp.saveMinutes(organizer, id, request(), ((Number) detail.get("rowVersion")).intValue(),
                Map.of("decisions", "", "publish", false));
        detail = bookings.detail(organizer, id);
        assertEquals("", Crypto.JSON.valueToTree(detail.get("minutes")).path("decisions").asText());
        followUp.saveMinutes(organizer, id, request(), ((Number) detail.get("rowVersion")).intValue(),
                Map.of("decisions", "最终决议", "publish", true));
        followUp.saveCoordination(organizer, id, request(), Map.of("key", key, "conclusion", "新结论"));
        assertEquals("最终决议", Crypto.JSON.valueToTree(bookings.detail(organizer, id).get("minutes")).path("decisions").asText());
    }

    @Test
    void coordinationOwnersReceiveAndKeepTheirIndividualDeadlines() {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        booking.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), booking);
        bookings.materials(employee, id, request(), Map.of("kind", "COORDINATION", "rows",
                List.of(ownedCoordination(Map.of("subject", "检测及分装", "expected", "完成")))));
        String key = values(attendee(organizer, id, employee), "materials").getFirst().get("attendeeId") + ":0";
        bookings.start(organizer, id, request());
        var first = employee.userId().toString();
        var second = outsider.userId().toString();
        String early = "2026-11-30T09:00:00Z", late = "2026-12-02T09:00:00Z";
        var result = Sql.map("key", key, "conclusion", "分别完成", "assigneeIds", List.of(first, second),
                "followUp", true, "assigneeDeadlines", Map.of(first, early));
        assertEquals(400, assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), result)).status);
        result.put("assigneeDeadlines", Map.of(first, early, second, late));
        followUp.saveCoordination(organizer, id, request(), result);
        assertEquals(result.get("assigneeDeadlines"), values(bookings.detail(organizer, id), "coordinationResults").getFirst().get("assigneeDeadlines"));
        bookings.end(organizer, id, request());
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true));
        var trackers = values(values(bookings.detail(organizer, id), "items").getFirst(), "trackers");
        var a = trackers.stream().filter(t -> employee.userId().equals(t.get("assigneeId"))).findFirst().orElseThrow();
        var b = trackers.stream().filter(t -> outsider.userId().equals(t.get("assigneeId"))).findFirst().orElseThrow();
        assertEquals(early, a.get("dueAt"));
        assertEquals(late, b.get("dueAt"));
        var untouched = followUp.item(outsider, (UUID) b.get("id"));
        String revised = "2026-12-01T09:00:00Z";
        result.put("assigneeDeadlines", Map.of(first, revised, second, late));
        followUp.saveCoordination(organizer, id, request(), result);
        assertEquals(revised, followUp.item(employee, (UUID) a.get("id")).get("dueAt"));
        assertEquals(untouched, followUp.item(outsider, (UUID) b.get("id")));
    }

    @Test
    void importedMaterialsReadingAndCoordinationWorkThroughPublishing() throws IOException {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("subject", "周报");
        booking.put("attendeeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
        booking.put("materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION"));
        booking.put("shareAll", true);
        booking.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), booking);
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        bookings.materials(employee, id, request(), Map.of("kind", "REPORT", "text", "线上内容"));
        assertNull(bookings.detail(employee, id).get("readingRevision"));
        String reportRevision = bookings.detail(outsider, id).get("readingRevision").toString();
        bookings.confirmReading(outsider, id, request(), reportRevision);
        assertNotNull(attendee(organizer, id, outsider).get("readMaterialAt"));
        assertFalse(attendee(employee, id, outsider).containsKey("readMaterialAt"));

        String reportingDepartment = "填报测试部-" + department;
        String disabledDepartment = "停用测试部-" + department;
        db.update("UPDATE iam.department SET name=? WHERE id=?", reportingDepartment, department);
        db.update("INSERT INTO iam.department(id,code,name,status) VALUES(?,?,?,'DISABLED')",
                request(), "OFF-" + department, disabledDepartment);
        String partnerDepartment = (String) db.required("SELECT name FROM iam.department WHERE code='ROOT'").get("name");
        byte[] template = workbooks.download(organizer, id, true);
        String options = "";
        try (var zip = new ZipInputStream(new ByteArrayInputStream(template))) {
            for (ZipEntry part; (part = zip.getNextEntry()) != null;)
                if (part.getName().equals("xl/worksheets/sheet4.xml")) options = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(options.contains(reportingDepartment));
        assertTrue(options.contains(partnerDepartment));
        assertFalse(options.contains(disabledDepartment));
        var wrongAuthor = filledWorkbook(template, "错误归属", "", Map.of("G", "姓名不符 " +
                attendee(organizer, id, employee).get("employeeNo")));
        assertEquals(400, assertThrows(ApiFault.class, () -> workbooks.importMaterials(organizer, id, request(),
                Map.of("file", wrongAuthor))).status);
        var outsideDepartment = ownedCoordination(Map.of("subject", "测试事项", "expected", "测试结果"));
        outsideDepartment.put("personId", admin.userId().toString());
        assertEquals(400, assertThrows(ApiFault.class, () -> bookings.materials(employee, id, request(),
                Map.of("kind", "COORDINATION", "rows", List.of(outsideDepartment)))).status);
        String file = filledWorkbook(template, "线下冲突内容", "", Map.of(
                "B", "需公司协调", "C", "协调合同", "D", "确定条款", "E", "确认合同",
                "F", reportingDepartment, "G", employeeLabel(employee),
                "H", partnerDepartment, "I", employeeLabel(employee)));
        assertEquals(404, assertThrows(ApiFault.class, () -> workbooks.download(employee, id, false)).status);
        var preview = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        assertEquals(List.of(), preview.get("errors"));
        assertEquals(true, values(preview, "materials").getFirst().get("conflict"));
        var imported = workbooks.importMaterials(organizer, id, request(), Map.of("file", file, "preview", preview.get("preview")));
        assertEquals(1, imported.get("imported"));
        assertEquals(1, imported.get("skipped"));
        assertTrue(values(attendee(organizer, id, employee), "materials").toString().contains("线上内容"));
        assertNull(attendee(organizer, id, outsider).get("readMaterialAt"));
        assertEquals(409, assertThrows(ApiFault.class,
                () -> bookings.confirmReading(outsider, id, request(), reportRevision)).status);
        assertEquals(409, assertThrows(ApiFault.class, () -> workbooks.importMaterials(organizer, id, request(),
                Map.of("file", file, "preview", preview.get("preview")))).status);
        var overwrite = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        String reportKey = values(overwrite, "materials").getFirst().get("key").toString();
        assertEquals(1, workbooks.importMaterials(organizer, id, request(),
                Map.of("file", file, "preview", overwrite.get("preview"), "overwrite", List.of(reportKey))).get("imported"));
        assertTrue(values(attendee(organizer, id, employee), "materials").toString().contains("线下冲突内容"));

        // 只有填报人和两段正文也能识别未受邀员工，预览阶段不写入或修改参会回复。
        Actor remoteEmployee = person();
        String remoteFile = filledWorkbook(template, "外地工作", "外地计划", Map.of("G", employeeLabel(remoteEmployee)));
        var remote = workbooks.importMaterials(organizer, id, request(), Map.of("file", remoteFile));
        assertEquals(true, remote.get("newInvitee"));
        assertEquals(2, values(bookings.detail(organizer, id), "attendees").size());
        assertEquals(true, workbooks.importMaterials(organizer, id, request(),
                Map.of("file", remoteFile, "preview", remote.get("preview"))).get("inviteeAdded"));
        var remoteAttendee = attendee(organizer, id, remoteEmployee);
        assertEquals("PENDING", remoteAttendee.get("reply"));
        assertEquals(2, values(remoteAttendee, "materials").size());
        assertTrue(remoteAttendee.toString().contains("外地计划"));
        assertTrue(remoteAttendee.toString().contains("EXCEL"));
        assertEquals(false, workbooks.importMaterials(organizer, id, request(), Map.of("file", remoteFile)).get("newInvitee"));
        bookings.reply(remoteEmployee, id, request(), Map.of("decision", "ACCEPTED"));
        assertFalse(hasPending(remoteEmployee, id));

        // 未阅读和未交材料都不阻止发起人开会。
        bookings.start(organizer, id, request());
        var materials = values(attendee(organizer, id, employee), "materials");
        String key = materials.stream().filter(row -> row.get("kind").equals("COORDINATION"))
                .findFirst().orElseThrow().get("attendeeId") + ":0";
        var conclusion = Sql.map("key", key, "conclusion", "签订补充协议", "assigneeId", employee.userId().toString(),
                "dueAt", Instant.now().plusSeconds(7200).toString(), "followUp", true);
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.saveCoordination(employee, id, request(), conclusion)).status);
        followUp.saveCoordination(organizer, id, request(), conclusion);
        bookings.end(organizer, id, request());
        conclusion.put("assigneeId", outsider.userId().toString());
        followUp.saveCoordination(organizer, id, request(), conclusion);
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        Actor additional = person();
        var tracking = List.of(Map.of("key", key, "assigneeIds", List.of(additional.userId().toString())));
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true, "coordinationTrackers", tracking));
        var assigned = values(bookings.detail(outsider, id), "items").getFirst();
        assertEquals("协调合同\n签订补充协议", assigned.get("content"));
        assertEquals(outsider.userId(), assigned.get("assigneeId"));
        assertEquals(key, assigned.get("coordinationKey"));
        assertEquals(1, values(bookings.detail(organizer, id), "items").size());
        assertEquals(Set.of(employee.userId(), outsider.userId(), additional.userId()),
                new HashSet<>(values(assigned, "trackers").stream().map(row -> row.get("assigneeId")).toList()));
        UUID item = (UUID) assigned.get("id");
        UUID originatorItem = (UUID) values(bookings.detail(employee, id), "items").getFirst().get("id");
        UUID additionalItem = (UUID) db.required("SELECT id FROM portal.meeting_item WHERE meeting_id=? AND assignee_id=?",
                id, additional.userId()).get("id");
        followUp.feedback(outsider, item, request(), Map.of("feedback", "原责任人已核对"));
        followUp.review(organizer, item, request(), Map.of("decision", "CONFIRMED"));
        assertEquals(409, assertThrows(ApiFault.class, () -> followUp.close(organizer, id, request())).status);
        followUp.feedback(employee, originatorItem, request(), Map.of("feedback", "发起人已核对"));
        followUp.review(organizer, originatorItem, request(), Map.of("decision", "CONFIRMED"));
        followUp.feedback(additional, additionalItem, request(), Map.of("feedback", "补充跟踪人员已核对"));
        followUp.review(organizer, additionalItem, request(), Map.of("decision", "CONFIRMED"));
        followUp.close(organizer, id, request());

        conclusion.put("departmentId", department.toString());
        conclusion.put("assigneeId", employee.userId().toString());
        conclusion.put("conclusion", "复核补充协议");
        Instant revisedDue = Instant.now().plusSeconds(10800).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        conclusion.put("dueAt", revisedDue.toString());
        followUp.saveCoordination(organizer, id, request(), conclusion);
        Map<String, Object> corrected = followUp.item(employee, originatorItem);
        assertEquals("协调合同\n复核补充协议", corrected.get("content"));
        assertEquals("PENDING", corrected.get("state"));
        assertEquals(revisedDue.toString(), corrected.get("dueAt"));
        assertTrue(values(corrected, "history").stream().anyMatch(entry -> "发起人已核对".equals(entry.get("text"))));
        assertEquals("CORRECTED", values(corrected, "history").getLast().get("state"));
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.item(outsider, item)).status);
        assertTrue(values(followUp.item(organizer, item), "history").stream().anyMatch(entry -> "原责任人已核对".equals(entry.get("text"))));
        assertEquals("PENDING", followUp.item(additional, additionalItem).get("state"));
        assertEquals("FOLLOW_UP", bookings.detail(organizer, id).get("state"));
        assertEquals(2, db.count("SELECT count(*) FROM portal.meeting_item WHERE meeting_id=? AND removed_at IS NULL", id));
        assertTrue(workbooks.download(organizer, id, false).length > 0);
    }

    @Test
    void markdownWeeklyMaterialImagesInheritVisibilityAndSurviveEditing() throws IOException {
        Actor otherInvitee = person();
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("attendeeIds", List.of(employee.userId().toString(), otherInvitee.userId().toString()));
        body.put("materialTypes", List.of("REPORT", "WEEKLY_PLAN"));
        body.put("shareAll", false);
        UUID id = bookings.create(organizer, request(), body);
        var png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 1, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", png);
        UUID image = request();
        String markdown = "1. 完成事项\n  1.1. 细项\n\n![图片](inline-image/" + image + ")";
        var upload = Map.of("id", image.toString(), "data", Base64.getEncoder().encodeToString(png.toByteArray()));
        bookings.materials(employee, id, request(), Map.of("kind", "REPORT", "markdown", markdown, "images", List.of(upload)));
        var report = values(attendee(organizer, id, employee), "materials").getFirst();
        UUID attendeeId = (UUID) report.get("attendeeId");
        var data = Crypto.JSON.valueToTree(report.get("data"));
        assertEquals(markdown, data.path("markdown").asText());
        assertTrue(data.path("text").asText().contains("[图片]"));
        assertEquals("image/png", bookings.materialImage(organizer, id, attendeeId, "REPORT", image).mediaType());
        assertNotNull(bookings.materialImage(employee, id, attendeeId, "REPORT", image));
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.materialImage(otherInvitee, id, attendeeId, "REPORT", image)).status);
        db.update("UPDATE portal.meeting_booking SET share_all=true WHERE id=?", id);
        assertNotNull(bookings.materialImage(otherInvitee, id, attendeeId, "REPORT", image));
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.materialImage(outsider, id, attendeeId, "REPORT", image)).status);

        bookings.materials(employee, id, request(), Map.of("kind", "REPORT", "markdown", markdown + "\n\n补充",
                "imageKeys", List.of(image.toString())));
        assertNotNull(bookings.materialImage(organizer, id, attendeeId, "REPORT", image));
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.materialImage(organizer, id, attendeeId, "WEEKLY_PLAN", image)).status);
        bookings.materials(employee, id, request(), Map.of("kind", "REPORT", "markdown", "已移除图片"));
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.materialImage(organizer, id, attendeeId, "REPORT", image)).status);

        // 结会时从原材料生成正文，同一上传标识在两种材料里也能找到各自的图片。
        for (String kind : List.of("REPORT", "WEEKLY_PLAN"))
            bookings.materials(employee, id, request(), Map.of("kind", kind, "markdown", markdown, "images", List.of(upload)));
        UUID second = request();
        var jpeg = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(60, 40, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpeg", jpeg);
        bookings.materials(employee, id, request(), Map.of("kind", "REPORT",
                "markdown", markdown + "\n![补图](inline-image/" + second + ")",
                "imageKeys", List.of(image.toString()), "images", List.of(Map.of("id", second.toString(),
                        "data", Base64.getEncoder().encodeToString(jpeg.toByteArray())))));
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        // 上周两图、本周一图，分别定位在同一员工行的工作内容格和计划格。
        var parts = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(workbooks.download(organizer, id, false)))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) parts.put(entry.getName(), zip.readAllBytes());
        }
        String sheet = new String(parts.get("xl/worksheets/sheet1.xml"), StandardCharsets.UTF_8);
        assertFalse(sheet.contains("上周工作内容图片"));
        assertFalse(sheet.contains("本周工作计划图片"));
        assertTrue(sheet.contains("〔图1〕\n〔图2〕"));
        String drawing = new String(parts.get("xl/drawings/drawing1.xml"), StandardCharsets.UTF_8);
        assertEquals(2, drawing.split("<xdr:col>3</xdr:col>", -1).length - 1);
        assertEquals(1, drawing.split("<xdr:col>4</xdr:col>", -1).length - 1);
        assertEquals(3, drawing.split("<xdr:row>2</xdr:row>", -1).length - 1);
        assertArrayEquals(png.toByteArray(), parts.get("xl/media/image1.png"));
        assertArrayEquals(bookings.materialImage(organizer, id, attendeeId, "REPORT", second).bytes(), parts.get("xl/media/image2.jpeg"));
        assertArrayEquals(png.toByteArray(), parts.get("xl/media/image3.png"));
        var completed = bookings.detail(organizer, id);
        var draft = (Map<?, ?>) completed.get("minutes");
        String summary = draft.get("materialsMarkdown").toString();
        for (String kind : List.of("REPORT", "WEEKLY_PLAN"))
            assertTrue(summary.contains("![图片](meeting-material-image/" + attendeeId + "/" + kind + "/" + image + ")"));
        assertFalse(summary.contains("inline-image/"));
        int version = ((Number) completed.get("rowVersion")).intValue();
        String decision = "IMS-RICH-1\n按期办理\n<table><tbody><tr><td>按期办理</td></tr></tbody></table>";
        followUp.saveMinutes(organizer, id, request(), version,
                Map.of("materialsMarkdown", summary, "decisions", decision, "publish", false));
        assertEquals(summary, ((Map<?, ?>) bookings.detail(organizer, id).get("minutes")).get("materialsMarkdown"));
        followUp.saveMinutes(organizer, id, request(), version + 1,
                Map.of("materialsMarkdown", summary, "decisions", decision, "publish", true));
        var published = (Map<?, ?>) bookings.detail(otherInvitee, id).get("minutes");
        assertEquals(summary, published.get("materialsMarkdown"));
        assertEquals(decision, published.get("decisions"));
        assertArrayEquals(png.toByteArray(), bookings.materialImage(otherInvitee, id, attendeeId, "WEEKLY_PLAN", image).bytes());
        db.update("UPDATE portal.meeting_booking SET share_all=false WHERE id=?", id);
        var unshared = (Map<?, ?>) bookings.detail(otherInvitee, id).get("minutes");
        assertFalse(unshared.containsKey("materialsMarkdown"));
        assertEquals(404, assertThrows(ApiFault.class,
                () -> bookings.materialImage(otherInvitee, id, attendeeId, "REPORT", image)).status);
    }

    @Test
    void organizerCanCorrectPublishedDecisionsAndManualTaskDeadline() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.put("trackFollowUp", true);
        UUID id = bookings.create(organizer, request(), body);
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        Instant due = Instant.now().plusSeconds(7200).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var task = Sql.map("content", "更新纪要附件", "assigneeId", employee.userId().toString(), "dueAt", due.toString());
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true, "decisions", "原决议", "items", List.of(task)));
        var submitted = bookings.detail(organizer, id);
        var item = (UUID) values(submitted, "items").getFirst().get("id");
        followUp.feedback(employee, item, request(), Map.of("feedback", "附件已更新"));
        followUp.review(organizer, item, request(), Map.of("decision", "CONFIRMED"));
        followUp.close(organizer, id, request());
        var closed = bookings.detail(organizer, id);
        int closedVersion = ((Number) closed.get("rowVersion")).intValue();
        var revisedDecisions = Map.<String, Object>of("decisions", "更正后的决议");
        assertEquals(404, assertThrows(ApiFault.class,
                () -> followUp.reviseDecisions(employee, id, request(), closedVersion, revisedDecisions)).status);
        assertEquals(409, assertThrows(ApiFault.class,
                () -> followUp.reviseDecisions(organizer, id, request(), version, revisedDecisions)).status);
        followUp.reviseDecisions(organizer, id, request(), closedVersion, revisedDecisions);
        var beforeMinutes = (Map<?,?>) closed.get("minutes");
        var afterMinutes = (Map<?,?>) bookings.detail(organizer, id).get("minutes");
        assertEquals(beforeMinutes.get("publishedAt"), afterMinutes.get("publishedAt"));
        assertEquals("更正后的决议", afterMinutes.get("decisions"));

        task.put("dueAt", due.plusSeconds(3600).toString());
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.reviseItem(employee, item, request(), task)).status);
        followUp.reviseItem(organizer, item, request(), task);
        var adjusted = followUp.item(employee, item);
        assertEquals("CONFIRMED", adjusted.get("state"));
        assertEquals(task.get("dueAt"), adjusted.get("dueAt"));
        assertEquals("CLOSED", bookings.detail(organizer, id).get("state"));
        assertEquals("附件已更新", values(adjusted, "history").getFirst().get("text"));
    }

    /** 手工事项在草稿中保留多人选择，发布后共同展示、独立反馈和审核。 */
    @Test
    void multipleTrackersShareOneManualItemWithIndependentFeedback() {
        var body = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        body.putAll(Map.of("trackFollowUp", true, "shareAll", false));
        UUID id = bookings.create(organizer, request(), body);
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        String due = Instant.now().plusSeconds(7200).toString();
        var task = Sql.map("content", "共同复核设备", "dueAt", due,
                "assigneeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
        var minutes = Sql.map("decisions", "共同复核", "items", List.of(task), "publish", false);
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, minutes);
        var saved = ((Map<?, ?>) bookings.detail(organizer, id).get("minutes")).get("items").toString();
        assertTrue(saved.contains(employee.userId().toString()));
        assertTrue(saved.contains(outsider.userId().toString()));
        minutes.put("publish", true);
        followUp.saveMinutes(organizer, id, request(), version + 1, minutes);

        var group = values(bookings.detail(employee, id), "items").getFirst();
        var published = bookings.detail(organizer, id);
        var assigned = values(published, "items");
        assertEquals(1, assigned.size());
        assertEquals(List.of("PENDING", "PENDING"), values(assigned.getFirst(), "trackers").stream()
                .map(tracker -> tracker.get("state")).toList());
        assertFalse(((Map<?, ?>) published.get("minutes")).containsKey("items"));
        UUID personal = (UUID) group.get("id");
        var other = values(group, "trackers").stream().filter(row -> outsider.userId().equals(row.get("assigneeId")))
                .findFirst().orElseThrow();
        UUID restricted = (UUID) other.get("id");
        assertNull(other.get("state"));
        assertEquals(false, other.get("canOpen"));
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.item(employee, restricted)).status);
        assertEquals("PENDING", attendeeTask(outsider, "#/meetings?item=" + restricted).get("state"));
        assertEquals(403, assertThrows(ApiFault.class, () -> followUp.remind(outsider, restricted, request())).status);
        followUp.remind(organizer, restricted, request());
        var reminder = values(portal.inbox(outsider, Map.of()), "items").stream()
                .filter(message -> "MEETING_ITEM_REMINDER".equals(message.get("kind"))).findFirst().orElseThrow();
        assertEquals("#/meetings?item=" + restricted, portal.readMessage(outsider, (UUID) reminder.get("id")).get("entry"));
        assertFalse(values(portal.inbox(employee, Map.of()), "items").stream()
                .anyMatch(message -> "MEETING_ITEM_REMINDER".equals(message.get("kind"))));
        followUp.feedback(employee, personal, request(), Map.of("feedback", "已检查接线"));
        assertEquals(409, assertThrows(ApiFault.class, () -> followUp.remind(organizer, personal, request())).status);
        followUp.review(organizer, personal, request(), Map.of("decision", "CONFIRMED"));
        assertEquals("PENDING", followUp.item(outsider, restricted).get("state"));

        Actor replacement = person();
        task.put("assigneeIds", List.of(employee.userId().toString(), replacement.userId().toString()));
        followUp.reviseItem(organizer, personal, request(), task);
        assertEquals("CONFIRMED", followUp.item(employee, personal).get("state"));
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.item(outsider, restricted)).status);
        assertEquals(404, assertThrows(ApiFault.class, () -> followUp.remind(organizer, restricted, request())).status);
        assertEquals(restricted, values(bookings.detail(organizer, id), "withdrawnItems").getFirst().get("id"));
        assertFalse(bookings.detail(employee, id).containsKey("withdrawnItems"));
        UUID replacementItem = (UUID) db.required("SELECT id FROM portal.meeting_item WHERE meeting_id=? AND assignee_id=?",
                id, replacement.userId()).get("id");
        followUp.feedback(replacement, replacementItem, request(), Map.of("feedback", "已检查外观"));
        followUp.review(organizer, replacementItem, request(), Map.of("decision", "CONFIRMED"));
        followUp.close(organizer, id, request());
        assertEquals("CLOSED", bookings.detail(organizer, id).get("state"));
    }

    /** 结会后，同部门不同填报人不能串行，线上和代填的汇报、计划均须并排。 */
    @Test
    void workbookIncludesEveryOnlineAndImportedEmployee() throws IOException {
        var otherDepartment = request();
        String otherDepartmentName = "会议隔离验收质量部";
        db.update("INSERT INTO iam.department(id,code,name) VALUES (?,?,?)",
                otherDepartment, "MEETING-" + otherDepartment.toString().substring(0, 8), otherDepartmentName);
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?", otherDepartment, outsider.userId());
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("attendeeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
        booking.put("materialTypes", List.of("REPORT", "WEEKLY_PLAN", "COORDINATION"));
        UUID id = bookings.create(organizer, request(), booking);
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        String workDetail = "\n" + "完成生产记录及工艺核对、清点样品和设备状态。".repeat(8) + "\n继续处理待确认事项。";
        for (var person : List.of(employee, outsider)) {
            bookings.materials(person, id, request(), Map.of("kind", "REPORT", "text", "线上汇报 " + person.userId() + workDetail));
            bookings.materials(person, id, request(), Map.of("kind", "WEEKLY_PLAN", "text", "线上计划 " + person.userId()));
            bookings.materials(person, id, request(), Map.of("kind", "COORDINATION", "rows", List.of(
                    ownedCoordination(Map.of("subject", "线上协调 " + person.userId(), "expected", "完成核对")),
                    ownedCoordination(Map.of("subject", "补充协调", "expected", "完成验收", "support", "请复核")))));
        }
        var remote = person();
        String file = filledWorkbook(workbooks.download(organizer, id, true), "外地汇报", "外地计划",
                Map.of("G", employeeLabel(remote)));
        var preview = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        workbooks.importMaterials(organizer, id, request(), Map.of("file", file, "preview", preview.get("preview")));
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());
        byte[] workbook = workbooks.download(organizer, id, false);
        var columns = List.of("employeeNo|工号", "name|填报人", "departmentName|填报部门",
                "report|上周工作内容", "plan|本周工作计划", "category|事项类别（需公司协调／需其他部门配合）",
                "coord|协调或配合事项", "support|需要协调或配合的内容", "expected|期望结果或验收标准",
                "department|配合部门", "conclusion|会议结论", "assignee|责任人", "dueAt|截止时间", "meetingDecision|会议决议");
        var rows = ImportWorkbook.readMeeting(workbook, "隔离会议", columns).stream().map(ImportWorkbook.Row::values).toList();
        var narratives = rows.stream().filter(row -> row.containsKey("report") || row.containsKey("plan")).toList();
        assertEquals(3, narratives.size());
        for (var person : List.of(employee, outsider)) {
            var row = narratives.stream().filter(item -> person.user().get("employeeNo").equals(item.get("employeeNo"))).findFirst().orElseThrow();
            assertEquals("线上汇报 " + person.userId() + workDetail, row.get("report"));
            assertEquals("线上计划 " + person.userId(), row.get("plan"));
            assertEquals(person.equals(outsider) ? otherDepartmentName : "会议隔离验收部门", row.get("departmentName"));
            assertEquals("1. 线上协调 " + person.userId() + "\n2. 补充协调", row.get("coord"));
            assertEquals("1. 完成核对\n2. 完成验收", row.get("expected"));
            assertEquals("2. 请复核", row.get("support"));
            assertEquals(1, rows.stream().filter(item -> row.get("employeeNo").equals(item.get("employeeNo"))).count());
        }
        var imported = narratives.stream().filter(row -> remote.user().get("employeeNo").equals(row.get("employeeNo"))).findFirst().orElseThrow();
        assertEquals("外地汇报", imported.get("report"));
        assertEquals("外地计划", imported.get("plan"));
    }

    @Test
    void personalWorkbookSupplementsOngoingAndPublishedMeetings() throws Exception {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of());
        UUID id = bookings.create(organizer, request(), booking);
        byte[] template = workbooks.download(organizer, id, true);
        String departmentCode = db.required("SELECT code FROM iam.department WHERE id=?", department).get("code").toString();
        var cells = new HashMap<>(Map.of("B", "需其他部门配合", "C", "核对交期", "E", "确认交期",
                "G", employeeLabel(outsider), "H", departmentCode, "I", employeeLabel(employee)));
        String file = filledWorkbook(template, "已完成核对", "本周交付", cells);
        var before = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        bookings.start(organizer, id, request());
        assertEquals(409, assertThrows(ApiFault.class, () -> workbooks.importMaterials(organizer, id, request(),
                Map.of("file", file, "preview", before.get("preview")))).status);
        var live = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        assertEquals(List.of(), live.get("errors"));
        assertEquals(3, workbooks.importMaterials(organizer, id, request(),
                Map.of("file", file, "preview", live.get("preview"))).get("imported"));
        assertEquals(3, values(attendee(organizer, id, outsider), "materials").size());
        assertFalse(hasPending(outsider, id));
        bookings.end(organizer, id, request());
        String latePlan = filledWorkbook(workbooks.download(organizer, id, true), "", "会后补交的计划",
                Map.of("G", employeeLabel(employee)));
        assertEquals(404, assertThrows(ApiFault.class, () -> workbooks.importMaterials(employee, id, request(),
                Map.of("file", latePlan))).status);
        var pendingMinutes = workbooks.importMaterials(organizer, id, request(), Map.of("file", latePlan));
        assertEquals(1, workbooks.importMaterials(organizer, id, request(),
                Map.of("file", latePlan, "preview", pendingMinutes.get("preview"))).get("imported"));
        var after = bookings.detail(organizer, id);
        followUp.saveMinutes(organizer, id, request(), ((Number) after.get("rowVersion")).intValue(),
                Map.of("publish", true, "decisions", "按计划执行"));
        var minutes = bookings.detail(organizer, id).get("minutes");
        cells.put("C", "补充物流安排");
        String extra = filledWorkbook(workbooks.download(organizer, id, true), "", "", cells);
        for (int expected : List.of(1, 0)) {
            var preview = workbooks.importMaterials(organizer, id, request(), Map.of("file", extra));
            assertEquals(expected, workbooks.importMaterials(organizer, id, request(), Map.of("file", extra,
                    "preview", preview.get("preview"), "overwrite", List.of("COORDINATION"))).get("imported"));
        }
        String materials = values(attendee(organizer, id, outsider), "materials").toString();
        assertTrue(materials.indexOf("核对交期") >= 0 && materials.indexOf("补充物流安排") > materials.indexOf("核对交期"));
        assertEquals(minutes, bookings.detail(organizer, id).get("minutes"));
    }

    @Test
    void inviteeCanAttendWithoutCoordinationAndClearPreviouslySubmittedItems() throws Exception {
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.put("materialTypes", List.of("COORDINATION"));
        booking.put("attendeeIds", List.of(employee.userId().toString(), outsider.userId().toString()));
        booking.put("shareAll", true);
        UUID id = bookings.create(organizer, request(), booking);
        bookings.reply(employee, id, request(), Map.of("decision", "ACCEPTED"));
        assertFalse(hasPending(employee, id));
        assertTrue(values(attendee(organizer, id, employee), "materials").isEmpty());

        var item = ownedCoordination(Map.of("subject", "协调会议场地", "expected", "确认地点"));
        bookings.materials(employee, id, request(), Map.of("kind", "COORDINATION", "rows", List.of(item)));
        String file = filledWorkbook(workbooks.download(organizer, id, true), "", "", Map.of(
                "C", "/", "D", "／", "E", "/", "F", "会议隔离验收部门", "G", employeeLabel(employee)));
        var preview = workbooks.importMaterials(organizer, id, request(), Map.of("file", file));
        assertEquals(List.of(), preview.get("errors"));
        assertEquals(0, workbooks.importMaterials(organizer, id, request(),
                Map.of("file", file, "preview", preview.get("preview"))).get("imported"));
        assertNotNull(bookings.detail(outsider, id).get("readingRevision"));
        assertEquals(1, values(attendee(organizer, id, employee), "materials").size());
        assertEquals(400, assertThrows(ApiFault.class, () -> bookings.materials(employee, id, request(),
                Map.of("kind", "COORDINATION", "rows", List.of(Map.of("subject", "未填完的事项"))))).status);
        bookings.materials(employee, id, request(), Map.of("kind", "COORDINATION", "rows", List.of()));
        assertTrue(values(attendee(organizer, id, employee), "materials").isEmpty());
        assertNull(bookings.detail(outsider, id).get("readingRevision"));
        assertFalse(hasPending(employee, id));
    }

    @Test
    void incompleteExportDistinguishesReplyAndOnlineOrImportedMaterial()throws Exception{
        var body=meeting(roomA,Instant.now().plusSeconds(3600),employee);
        body.put("attendeeIds",List.of(employee.userId().toString(),outsider.userId().toString()));
        body.put("materialTypes",List.of("REPORT","WEEKLY_PLAN","COORDINATION"));
        UUID id=bookings.create(organizer,request(),body);
        bookings.reply(employee,id,request(),Map.of("decision","ACCEPTED"));
        bookings.materials(employee,id,request(),Map.of("kind","REPORT","text","无新增事项"));
        String file=filledWorkbook(workbooks.download(organizer,id,true),"Excel已完成工作","无新增计划",Map.of("G",employeeLabel(outsider)));
        var preview=workbooks.importMaterials(organizer,id,request(),Map.of("file",file));
        workbooks.importMaterials(organizer,id,request(),Map.of("file",file,"preview",preview.get("preview")));
        var rows=incompleteRows(incomplete.download(organizer,id));
        assertEquals(1,rows.stream().filter(row->row.get("环节").equals("会前填写")).count());
        assertEquals(Set.of("本周工作计划"),rows.stream().filter(row->row.get("姓名").equals(employee.user().get("name"))).map(row->row.get("具体事项")).collect(java.util.stream.Collectors.toSet()));
        assertTrue(rows.stream().anyMatch(row->row.get("姓名").equals(outsider.user().get("name"))&&row.get("环节").equals("参会回复")));
        assertFalse(rows.stream().anyMatch(row->row.get("具体事项").equals("上周工作内容")));
        assertTrue(rows.stream().allMatch(row->row.get("逾期情况").equals("待完成（未到期）")));
    }

    @Test
    void incompleteExportUsesCurrentSharedReadingRevisionAndSkipsDeclinedPeople()throws Exception{
        var body=meeting(roomA,Instant.now().plusSeconds(3600),employee);
        body.put("attendeeIds",List.of(employee.userId().toString(),outsider.userId().toString()));body.put("materialTypes",List.of("REPORT"));body.put("shareAll",true);
        UUID id=bookings.create(organizer,request(),body);
        bookings.materials(employee,id,request(),Map.of("kind","REPORT","text","第一版"));
        String revision=bookings.detail(outsider,id).get("readingRevision").toString();
        bookings.confirmReading(outsider,id,request(),revision);
        assertFalse(incompleteRows(incomplete.download(organizer,id)).stream().anyMatch(row->row.get("环节").equals("会前资料确认")));
        bookings.materials(employee,id,request(),Map.of("kind","REPORT","text","第二版"));
        var rows=incompleteRows(incomplete.download(organizer,id));
        assertEquals(1,rows.stream().filter(row->row.get("环节").equals("会前资料确认")&&row.get("姓名").equals(outsider.user().get("name"))).count());
        bookings.reply(outsider,id,request(),Map.of("decision","DECLINED","reason","无法参会"));
        assertFalse(incompleteRows(incomplete.download(organizer,id)).stream().anyMatch(row->row.get("姓名").equals(outsider.user().get("name"))));
    }

    @Test
    void incompleteExportTracksActualPublishedFollowUpAndNextResponsiblePerson()throws Exception{
        var body=meeting(roomA,Instant.now().plusSeconds(3600),employee);body.put("materialTypes",List.of());body.put("trackFollowUp",true);
        UUID id=bookings.create(organizer,request(),body);bookings.reply(employee,id,request(),Map.of("decision","ACCEPTED"));
        bookings.start(organizer,id,request());bookings.end(organizer,id,request());
        var item=Map.of("content","=这是一项待办而不是公式","assigneeId",outsider.userId().toString(),"dueAt",Instant.now().minusSeconds(60).toString());
        followUp.saveMinutes(organizer,id,request(),3,Map.of("decisions","落实安排","items",List.of(item),"publish",false));
        assertTrue(incompleteRows(incomplete.download(organizer,id)).isEmpty());
        followUp.saveMinutes(organizer,id,request(),4,Map.of("decisions","落实安排","items",List.of(item),"publish",true));
        var rows=incompleteRows(incomplete.download(organizer,id));assertEquals(1,rows.size());assertEquals("已逾期",rows.getFirst().get("逾期情况"));
        UUID task=(UUID)values(bookings.detail(organizer,id),"items").getFirst().get("id");
        followUp.feedback(outsider,task,request(),Map.of("feedback","已完成，等待确认"));
        var review=incompleteRows(incomplete.download(organizer,id)).getFirst();
        assertEquals("待发起人确认",review.get("当前状态"));assertEquals(organizer.user().get("name"),review.get("下一步处理人"));assertEquals("不适用（未设置确认期限）",review.get("逾期情况"));
        followUp.review(organizer,task,request(),Map.of("decision","RETURNED","reason","请补充凭据"));
        assertEquals("退回待补充",incompleteRows(incomplete.download(organizer,id)).getFirst().get("当前状态"));
        followUp.feedback(outsider,task,request(),Map.of("feedback","补充完成"));followUp.review(organizer,task,request(),Map.of("decision","CONFIRMED"));
        assertTrue(incompleteRows(incomplete.download(organizer,id)).isEmpty());
    }

    @Test
    void incompleteExportKeepsLegacyMergedMaterialRules()throws Exception{
        var body=meeting(roomA,Instant.now().plusSeconds(3600),employee);
        body.put("collectMaterials",true);body.put("materialUserIds",List.of(employee.userId().toString()));
        UUID id=bookings.create(organizer,request(),body);
        assertTrue(incompleteRows(incomplete.download(organizer,id)).stream().anyMatch(row->row.get("具体事项").equals("会前材料（原版合并填报）")));
        bookings.materials(employee,id,request(),Map.of("report","已完成上周工作","topics","暂无新增议题"));
        var rows=incompleteRows(incomplete.download(organizer,id));
        assertEquals(1,rows.size());assertEquals("参会回复",rows.getFirst().get("环节"));
        assertFalse(rows.stream().anyMatch(row->row.get("具体事项").equals("本周工作计划")));
    }

    @Test
    void incompleteAggregateOnlyIncludesOwnMeetingsAndRetainsOlderRows()throws Exception{
        var first=meeting(roomA,Instant.now().plusSeconds(3600),employee);first.put("subject","本人会议甲");first.put("materialTypes",List.of());
        UUID a=bookings.create(organizer,request(),first);
        var second=meeting(roomA,Instant.now().plusSeconds(7200),employee);second.put("subject","本人会议乙");second.put("materialTypes",List.of());UUID b=bookings.create(organizer,request(),second);
        var other=meeting(roomB,Instant.now().plusSeconds(10800),employee);other.put("subject","他人会议");bookings.create(outsider,request(),other);
        assertEquals(Set.of("本人会议甲","本人会议乙"),incompleteRows(incomplete.download(organizer,null)).stream().map(row->row.get("会议名称")).collect(java.util.stream.Collectors.toSet()));
        assertEquals(404,assertThrows(ApiFault.class,()->incomplete.download(employee,a)).status);assertEquals(404,assertThrows(ApiFault.class,()->incomplete.download(admin,a)).status);
        bookings.cancel(organizer,b,request(),Map.of("reason","取消安排"));
        assertEquals(1,incompleteRows(incomplete.download(organizer,null)).size());
        db.update("UPDATE portal.meeting_attendee SET removed_at=CURRENT_TIMESTAMP WHERE meeting_id=?",a);
        assertTrue(incompleteRows(incomplete.download(organizer,null)).isEmpty());
        assertTrue(incompleteRows(incomplete.download(admin,null)).isEmpty());
    }

    /** 读取实际XLSX的表头和单元格，并验证冻结、筛选及文本安全，不复制报表业务判定。 */
    private static List<Map<String,String>> incompleteRows(byte[] workbook)throws Exception{
        try(var zip=new ZipInputStream(new ByteArrayInputStream(workbook))){
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                if(!entry.getName().equals("xl/worksheets/sheet1.xml"))continue;
                var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
                var doc=factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));
                assertEquals(0,doc.getElementsByTagNameNS("*","f").getLength());assertEquals(1,doc.getElementsByTagNameNS("*","autoFilter").getLength());assertEquals(1,doc.getElementsByTagNameNS("*","pane").getLength());
                var rows=doc.getElementsByTagNameNS("*","row");var headers=new ArrayList<String>();var result=new ArrayList<Map<String,String>>();
                for(int n=1;n<rows.getLength();n++){
                    var cells=((org.w3c.dom.Element)rows.item(n)).getElementsByTagNameNS("*","c");var row=new LinkedHashMap<String,String>();
                    for(int c=0;c<cells.getLength();c++){String value=cells.item(c).getTextContent();if(n==1)headers.add(value);else row.put(headers.get(c),value);}
                    if(n>1)result.add(row);
                }return result;
            }
        }throw new AssertionError("未生成未完成事项工作表");
    }

    private Map<String, Object> ownedCoordination(Map<String, String> material) {
        var row = new HashMap<String, Object>(material);
        row.put("departmentId", department.toString());
        row.put("personId", employee.userId().toString());
        return row;
    }

    private String employeeLabel(Actor actor) {
        return db.required("SELECT name||' '||employee_no AS label FROM iam.user_account WHERE id=?",
                actor.userId()).get("label").toString();
    }

    /** 已有会议补录多部门、多人材料，不将材料作者登记为受邀员工。 */
    @Test
    void importsWeeklySummaryIntoExistingMeetingBeforeMinutesPublication() throws IOException {
        UUID child = request();
        String parentCode = db.required("SELECT code FROM iam.department WHERE id=?", department).get("code").toString();
        String childCode = "QC-" + child.toString().substring(0, 8);
        db.update("INSERT INTO iam.department(id,code,name,parent_id) VALUES (?,?,?,?)",
                child, childCode, "隔离验收子部门", department);
        db.update("UPDATE iam.user_account SET department_id=? WHERE id=?", child, outsider.userId());
        Actor secondAssignee = person();
        db.update("UPDATE iam.user_account SET department_id=?,name=? WHERE id=?", child, "周会第二责任人", secondAssignee.userId());
        db.update("""
                INSERT INTO iam.department_manager(id,department_id,user_id,duty_type,valid_from,change_reason,changed_by)
                VALUES (?,?,?,'DEPARTMENT_MANAGER',CURRENT_TIMESTAMP,'周会补录验收',?)
                """, request(), child, outsider.userId(), admin.userId());
        var booking = meeting(roomA, Instant.now().plusSeconds(3600), employee);
        booking.putAll(Map.of("materialTypes", List.of(), "shareAll", true, "trackFollowUp", true));
        UUID id = bookings.create(organizer, request(), booking);
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());

        String employeeWithNumber = employeeLabel(employee).replace(" MEETING-", "+MEETING-");
        var bytes = weeklySummary(childCode, parentCode, employeeLabel(outsider), employeeLabel(employee),
                new CoordinationParties(parentCode + "＋" + childCode, employeeWithNumber + "、周会第二责任人"));
        LocalDate date = LocalDate.parse("2026-11-23");
        assertEquals(404, assertThrows(ApiFault.class, () -> weeklyImports.importSummary(employee, id, request(), date,
                null, new ByteArrayInputStream(bytes))).status);
        assertThrows(ApiFault.class, () -> weeklyImports.importSummary(organizer, id, request(), date.plusDays(1),
                null, new ByteArrayInputStream(bytes)));
        Actor sameName = person();
        db.update("UPDATE iam.user_account SET name=? WHERE id=?", "周会第二责任人", sameName.userId());
        var ambiguous = weeklyImports.importSummary(organizer, id, request(), date, null, new ByteArrayInputStream(bytes));
        assertEquals(List.of("「协调事宜」第 2 行：未能唯一匹配责任人「周会第二责任人」，请填写姓名和工号"), ambiguous.get("errors"));
        db.update("UPDATE iam.user_account SET name=? WHERE id=?", "同名验收员工 " + sameName.userId(), sameName.userId());
        var preview = weeklyImports.importSummary(organizer, id, request(), date, null, new ByteArrayInputStream(bytes));
        assertEquals(List.of(), preview.get("errors"));
        assertEquals(4, values(preview, "materials").size());
        assertEquals(1, values(bookings.detail(organizer, id), "attendees").size());
        var imported = weeklyImports.importSummary(organizer, id, request(), date,
                (String) preview.get("preview"), new ByteArrayInputStream(bytes));
        assertEquals(4, imported.get("imported"));
        var author = attendee(organizer, id, outsider);
        assertEquals(true, author.get("materialOnly"));
        assertNull(author.get("reply"));
        assertEquals(404, assertThrows(ApiFault.class, () -> bookings.detail(outsider, id)).status);
        assertFalse(hasPending(outsider, id));
        var details = bookings.detail(organizer, id);
        String drafted = ((Map<?, ?>) details.get("minutes")).get("materialsText").toString();
        assertTrue(drafted.contains("会议隔离验收部门 / 隔离验收子部门"));
        assertTrue(drafted.contains("上周事项"));
        assertTrue(drafted.contains("同一合并名称下的第二行"));
        assertTrue(drafted.contains("本周事项"));
        assertTrue(drafted.contains("备注：保留备注"));
        assertFalse(drafted.contains("上一周旧数据"));
        assertFalse(drafted.contains("忽略问题"));
        assertEquals("AWAITING_MINUTES", details.get("state"));
        var materials = values(author, "materials");
        var coordination = materials.stream().filter(m -> "COORDINATION".equals(m.get("kind"))).findFirst().orElseThrow();
        assertTrue(coordination.get("data").toString().contains("DEPARTMENT"));
        var rows = Crypto.JSON.valueToTree(coordination.get("data")).path("rows");
        assertEquals("11.24", rows.get(0).path("deadlineText").asText());
        assertEquals("2026-11-24 17:00", rows.get(1).path("deadlineText").asText());
        assertEquals("12.18", rows.get(2).path("deadlineText").asText());
        assertEquals("两周", rows.get(3).path("deadlineText").asText());
        assertEquals("12月之前", rows.get(4).path("deadlineText").asText());
        assertEquals("2026/11/25 17:30", rows.get(5).path("deadlineText").asText());
        assertFalse(rows.get(3).has("dueAt"));
        assertFalse(rows.get(5).has("assigneeId"));
        assertTrue(rows.get(0).hasNonNull("assigneeId"));
        assertEquals(List.of(department.toString(), child.toString()), rows.get(0).path("departments").valueStream()
                .map(unit -> unit.path("id").asText()).toList());
        assertEquals(List.of(employee.userId().toString(), secondAssignee.userId().toString()), rows.get(0).path("assignees").valueStream()
                .map(person -> person.path("id").asText()).toList());
        var employeeMaterials = values(attendee(organizer, id, employee), "materials");
        var companyRow = Crypto.JSON.valueToTree(employeeMaterials.getFirst().get("data")).path("rows").get(0);
        assertEquals("COMPANY", companyRow.path("category").asText());
        assertEquals("/", companyRow.path("deadlineText").asText());
        var repeated = weeklyImports.importSummary(organizer, id, request(), date, null, new ByteArrayInputStream(bytes));
        assertTrue(values(repeated, "materials").stream().allMatch(row -> Boolean.TRUE.equals(row.get("conflict"))));
        assertEquals(0, weeklyImports.importSummary(organizer, id, request(), date, (String) repeated.get("preview"),
                new ByteArrayInputStream(bytes)).get("imported"));

        var update = Sql.map("key", author.get("id") + ":3", "conclusion", "确定计划",
                "assigneeId", employee.userId().toString(), "deadlineText", "下次周会前", "followUp", false);
        followUp.saveCoordination(organizer, id, request(), update);
        var result = values(bookings.detail(organizer, id), "coordinationResults").getFirst();
        assertEquals("下次周会前", result.get("deadlineText"));
        assertNull(result.get("dueAt"));
        update.put("followUp", true);
        assertThrows(ApiFault.class, () -> followUp.saveCoordination(organizer, id, request(), update));
        update.put("dueAt", "2026-12-07T09:00:00Z");
        followUp.saveCoordination(organizer, id, request(), update);
        result = values(bookings.detail(organizer, id), "coordinationResults").getFirst();
        assertEquals("下次周会前", result.get("deadlineText"));
        assertEquals("2026-12-07T09:00:00Z", result.get("dueAt"));

        String multiKey = author.get("id") + ":0";
        var multiResult = Sql.map("key", multiKey, "conclusion", "共同处理", "followUp", true,
                "dueAt", "2026-12-07T09:00:00Z");
        followUp.saveCoordination(organizer, id, request(), multiResult);
        int version = ((Number) bookings.detail(organizer, id).get("rowVersion")).intValue();
        followUp.saveMinutes(organizer, id, request(), version, Map.of("publish", true));
        var linked = values(bookings.detail(organizer, id), "items").stream()
                .filter(item -> multiKey.equals(item.get("coordinationKey"))).findFirst().orElseThrow();
        assertEquals(Set.of(outsider.userId(), employee.userId(), secondAssignee.userId()),
                new HashSet<>(values(linked, "trackers").stream().map(person -> person.get("assigneeId")).toList()));
    }

    /** 研发分部未单独登记时，研发部负责人名下仍能查到各页的工作内容。 */
    @Test @Transactional
    void weeklySummaryImportsBothResearchSectionsUnderResearchDepartment() throws IOException {
        for (var lead : Map.of("YF", outsider, "QA", person(), "QC", person()).entrySet()) {
            UUID unit = (UUID) db.required("SELECT id FROM iam.department WHERE code=?", lead.getKey()).get("id");
            db.update("UPDATE iam.user_account SET department_id=? WHERE id=?", unit, lead.getValue().userId());
            db.update("""
                    INSERT INTO iam.department_manager(id,department_id,user_id,duty_type,valid_from,change_reason,changed_by)
                    VALUES (?,?,?,'DEPARTMENT_MANAGER',CURRENT_TIMESTAMP,'周会补录验收',?)
                    """, request(), unit, lead.getValue().userId(), admin.userId());
        }
        String partner = db.required("SELECT code FROM iam.department WHERE id=?", department).get("code").toString();
        UUID id = bookings.create(organizer, request(), meeting(roomA, Instant.now().plusSeconds(3600), employee));
        bookings.start(organizer, id, request());
        bookings.end(organizer, id, request());

        var bytes = weeklySummary("研发三部", partner, employeeLabel(outsider), employeeLabel(employee),
                "研发部", "研发四部", "QA", "QC");
        var date = LocalDate.parse("2026-11-23");
        var preview = weeklyImports.importSummary(organizer, id, request(), date, null, new ByteArrayInputStream(bytes));
        assertEquals(List.of(), preview.get("errors"));
        var previewMaterials = values(preview, "materials");
        assertEquals(8, previewMaterials.size());
        assertEquals(List.of("质量保证部", "质量保证部"), previewMaterials.stream()
                .filter(row -> "QA".equals(row.get("sheet"))).map(row -> row.get("department")).toList());
        assertEquals(List.of("质量检定部", "质量检定部"), previewMaterials.stream()
                .filter(row -> "QC".equals(row.get("sheet"))).map(row -> row.get("department")).toList());
        assertEquals(8, weeklyImports.importSummary(organizer, id, request(), date, (String) preview.get("preview"),
                new ByteArrayInputStream(bytes)).get("imported"));

        var materials = values(attendee(organizer, id, outsider), "materials");
        for (String kind : List.of("REPORT", "WEEKLY_PLAN")) {
            var material = materials.stream().filter(row -> kind.equals(row.get("kind"))).findFirst().orElseThrow();
            var data = Crypto.JSON.valueToTree(material.get("data"));
            assertEquals("研发部", data.path("author").path("department").asText());
            for (String sheet : List.of("研发部", "研发三部", "研发四部"))
                assertTrue(data.path("text").asText().contains("【" + sheet + "】"));
        }
    }

    /** 按模板列顺序构造测试 XLSX，日期和名称与合并区域一致。 */
    private static byte[] weeklySummary(String child, String partner, String author, String assignee, String... extraSheets) throws IOException {
        return weeklySummary(child, partner, author, assignee, new CoordinationParties(partner, assignee), extraSheets);
    }

    private record CoordinationParties(String partners, String assignees) {}

    private static byte[] weeklySummary(String child, String partner, String author, String assignee,
                                        CoordinationParties firstParties, String... extraSheets) throws IOException {
        var file = new ByteArrayOutputStream();
        var bindings = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
        var sheets = new ArrayList<>(List.of("协调事宜", child));
        sheets.addAll(List.of(extraSheets));
        var workbook = new StringBuilder("<workbook xmlns:r=\"" + bindings + "\"><sheets>");
        var relationships = new StringBuilder("<Relationships>");
        var headers = List.of("序号", "事项类别", "具体事宜", "需协调 / 配合什么", "期望结果 /验收标准", "填报部门", "填报人+工号",
                "配合部门", "责任人（姓名+工号）", "截止时间");
        var first = weeklyRow(2, List.of("1", "需其他部门配合", "协调设备", "提供帮助", "核对完成", child,
                author, firstParties.partners(), firstParties.assignees(), "11.24"));
        // Excel 可能把直接输入的 11.24 保存成数值而不是字符串。
        var coordination = "<worksheet><sheetData>" + weeklyRow(1, headers)
                + first.replace(cell("J2", "11.24"), "<c r=\"J2\"><v>11.24</v></c>")
                + weeklyRow(3, List.of("2", "需公司协调", "同步公司资源", "", "确认资源安排", partner,
                assignee, "公司", author, "/"))
                + weeklyRow(4, List.of("3", "需其他部门配合", "确认维修完成", "", "验收完成", child,
                author, partner, assignee, "46350.7083333333"))
                .replace(cell("J4", "46350.7083333333"), "<c r=\"J4\" s=\"1\"><v>46350.7083333333</v></c>")
                + weeklyRow(5, List.of("4", "需其他部门配合", "确认调试完成", "", "运行正常", child,
                author, partner, assignee, "12.18"))
                + weeklyRow(6, List.of("5", "需其他部门配合", "协调维修窗口", "", "确定窗口", child,
                author, partner, assignee, "两周"))
                + weeklyRow(7, List.of("6", "需其他部门配合", "准备年底台账", "", "确认完成", child,
                author, partner, assignee, "12月之前"))
                + weeklyRow(8, List.of("7", "需其他部门配合", "确认维修工单", "", "办结工单", child,
                author, partner, "", "2026/11/25 17:30")) + "</sheetData></worksheet>";
        var report = "<worksheet><sheetData>" + weeklyRow(1, List.of("日期", "名称", "序号", "事项说明", "备注"))
                + weeklyRow(2, List.of("2026.11.16", "上周总结", "1", "上一周旧数据"))
                + weeklyRow(3, List.of("2026.11.23", "上周总结", "1", "上周事项", "保留备注"))
                + weeklyRow(4, List.of("", "", "2", "同一合并名称下的第二行"))
                + weeklyRow(5, List.of("", "本周计划", "1", "本周事项"))
                + weeklyRow(6, List.of("", "需解决问题", "1", "忽略问题")) + "</sheetData>"
                + "<mergeCells><mergeCell ref=\"A3:A6\"/><mergeCell ref=\"B3:B4\"/></mergeCells></worksheet>";
        try (var zip = new ZipOutputStream(file)) {
            String styles = "<styleSheet><cellXfs><xf numFmtId=\"0\"/><xf numFmtId=\"22\"/></cellXfs></styleSheet>";
            var parts = new LinkedHashMap<String, String>();
            for (int index = 0; index < sheets.size(); index++) {
                String ref = "rId" + (index + 1);
                String sheetPath = "worksheets/sheet" + (index + 1) + ".xml";
                workbook.append("<sheet name=\"").append(sheets.get(index)).append("\" r:id=\"").append(ref).append("\"/>");
                relationships.append("<Relationship Id=\"").append(ref).append("\" Type=\"").append(bindings)
                        .append("/worksheet\" Target=\"").append(index == 0 ? "" : "/xl/").append(sheetPath).append("\"/>");
                parts.put("xl/" + sheetPath, index == 0 ? coordination : report);
            }
            parts.put("xl/workbook.xml", workbook.append("</sheets></workbook>").toString());
            parts.put("xl/_rels/workbook.xml.rels", relationships.append("</Relationships>").toString());
            parts.put("xl/styles.xml", styles);
            for (var entry : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return file.toByteArray();
    }

    private static String weeklyRow(int number, List<String> values) {
        var row = new StringBuilder("<row r=\"" + number + "\">");
        for (int i = 0; i < values.size(); i++) {
            if (!values.get(i).isEmpty()) row.append(cell((char) ('A' + i) + Integer.toString(number), values.get(i)));
        }
        return row.append("</row>").toString();
    }

    /** 使用发起人下载的真实模板，只替换员工可填写的正文和协调行。 */
    private static String filledWorkbook(byte[] template, String report, String plan, Map<String, String> values)
            throws IOException {
        var filled = new ByteArrayOutputStream();
        try (var source = new ZipInputStream(new ByteArrayInputStream(template));
             var target = new ZipOutputStream(filled)) {
            for (ZipEntry part; (part = source.getNextEntry()) != null;) {
                String xml = new String(source.readAllBytes(), StandardCharsets.UTF_8);
                if (part.getName().equals("xl/worksheets/sheet1.xml") && !report.isEmpty())
                    xml = xml.replace("<c r=\"A2\" s=\"2\"/>", cell("A2", report));
                if (part.getName().equals("xl/worksheets/sheet2.xml") && !plan.isEmpty())
                    xml = xml.replace("<c r=\"A2\" s=\"2\"/>", cell("A2", plan));
                if (part.getName().equals("xl/worksheets/sheet3.xml")) {
                    int end = xml.indexOf("</row>", xml.indexOf("<row r=\"2\">"));
                    String cells = new TreeMap<>(values).entrySet().stream().map(entry -> cell(entry.getKey() + "2",
                            entry.getValue())).collect(java.util.stream.Collectors.joining());
                    xml = xml.substring(0, end) + cells + xml.substring(end);
                }
                target.putNextEntry(new ZipEntry(part.getName()));
                target.write(xml.getBytes(StandardCharsets.UTF_8));
                target.closeEntry();
            }
        }
        return Base64.getEncoder().encodeToString(filled.toByteArray());
    }

    private static String cell(String coordinate, String value) {
        return "<c r=\"" + coordinate + "\" t=\"inlineStr\"><is><t>" + value + "</t></is></c>";
    }

    private Map<String, Object> attendeeTask(Actor actor, String entry) {
        var tasks = values(portal.tasks(actor, Map.of()), "items").stream()
                .filter(task -> entry.equals(task.get("entry"))).toList();
        assertEquals(1, tasks.size());
        return tasks.getFirst();
    }

    /** 必填汇报和邀请使用同一办理资格；拒绝后取消待办，重新接受后恢复。 */
    @Test void declinedAttendeeHasNoMaterialTaskUntilAcceptingAgain() {
        var body = meeting(roomA,Instant.now().plusSeconds(3600),employee);
        body.put("materialTypes",List.of("REPORT"));
        UUID id = bookings.create(organizer,request(),body);
        bookings.reply(employee,id,request(),Map.of("decision","DECLINED","reason","时间冲突"));
        assertFalse(hasPending(employee,id));
        assertEquals(false,bookings.detail(employee,id).get("canSubmitMaterials"));
        bookings.reply(employee,id,request(),Map.of("decision","ACCEPTED"));
        assertTrue(hasPending(employee,id));
        bookings.materials(employee,id,request(),Map.of("kind","REPORT","text","已完成汇报"));
        assertFalse(hasPending(employee,id));
    }

    private boolean hasPending(Actor actor, UUID id) {
        String entry = "#/meetings?id=" + id;
        return values(portal.tasks(actor, Map.of("category", "HANDLING")), "items").stream()
                .map(row -> (String) row.get("entry"))
                .anyMatch(link -> link.equals(entry) || link.startsWith(entry + "&"));
    }

    private Map<String, Object> attendee(Actor viewer, UUID meeting, Actor person) {
        return values(bookings.detail(viewer, meeting), "attendees").stream()
                .filter(row -> person.userId().equals(row.get("userId"))).findFirst().orElseThrow();
    }

    private Map<String, Object> urgent(UUID room, Instant starts, Actor invited) {
        var result = meeting(room, starts, invited);
        result.put("urgent", true);
        return result;
    }

    private Map<String, Object> meeting(UUID room, Instant starts, Actor invited) {
        var result = schedule(room, starts, List.of(invited), List.of());
        result.put("subject", "隔离会议");
        result.put("kind", "ORDINARY");
        return result;
    }

    private Map<String, Object> schedule(UUID room, Instant starts, List<Actor> invited, List<Actor> required) {
        return Sql.map("roomId", room.toString(), "startsAt", starts.toString(), "endsAt", starts.plusSeconds(1800).toString(),
                "attendeeIds", invited.stream().map(a -> a.userId().toString()).toList(),
                "materialUserIds", required.stream().map(a -> a.userId().toString()).toList());
    }

    private Actor person() {
        UUID id = request();
        String no = "MEETING-" + id, password = Crypto.token();
        db.update("""
                INSERT INTO iam.user_account(id,employee_no,name,department_id,company_email,password_hash,password_setup_required)
                VALUES (?,?,?,?,?,?,false)
                """, id, no, "会议验收员工 " + id.toString().substring(0, 8), department, no + "@biolink.com", Crypto.password(password));
        return login(no, password);
    }

    private Actor grant(Actor actor, String role) {
        assertEquals(1, db.update("""
                INSERT INTO iam.user_role(id,user_id,role_id,valid_from,assigned_by,module,role_code)
                SELECT ?,?,id,CURRENT_TIMESTAMP,?,module,code FROM iam.role WHERE module='PLATFORM' AND code=?
                """, request(), actor.userId(), admin.userId(), role));
        return identity.background(actor.sessionId());
    }

    private Actor login(String no, String password) {
        var result = identity.login(Sql.map("employeeNo", no, "password", password), request(), "meeting-test-" + request());
        return identity.authenticate(result.get("token").toString());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> values(Map<String, Object> response, String field) {
        return (List<Map<String, Object>>) response.get(field);
    }

    private static UUID request() {
        return UUID.randomUUID();
    }
}

