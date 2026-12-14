"""从已迁移的本机独立平台库导出逻辑结构，只读取系统目录和 Flyway 元数据。"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import zlib


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / "backend/src/main/resources/db/platform"
DOCUMENT = ROOT / "docs/design/platform-schema.md"

# 不导出业务行、实例标识、登录用户或动态审计子分区。按 C 排序，避免依赖数据库区域设置。
CATALOG = """
SET search_path TO pg_catalog;
SET TIME ZONE 'UTC';
WITH domains AS (
    SELECT oid, nspname FROM pg_namespace WHERE nspname !~ '^pg_' AND nspname <> 'information_schema'
), objects AS (
    SELECT c.oid, nspname AS domain, c.relname AS name, c.relkind AS kind,
           obj_description(c.oid, 'pg_class') AS comment, pg_get_partkeydef(c.oid) AS partkey,
           CASE WHEN relkind='v' THEN pg_get_viewdef(c.oid, true) END AS view_sql,
           (SELECT json_agg(json_build_array(a.attname,format_type(a.atttypid,a.atttypmod),
                   a.attnotnull,pg_get_expr(d.adbin,d.adrelid),col_description(a.attrelid,a.attnum),
                   a.attidentity,a.attgenerated) ORDER BY a.attnum)
            FROM pg_attribute a LEFT JOIN pg_attrdef d ON d.adrelid=a.attrelid AND d.adnum=a.attnum
            WHERE a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped) AS columns,
           (SELECT json_agg(json_build_array(conname,contype,pg_get_constraintdef(oid)) ORDER BY conname COLLATE "C")
            FROM pg_constraint WHERE conrelid=c.oid) AS constraints,
           (SELECT json_agg(pg_get_indexdef(i.indexrelid) ORDER BY idx.relname COLLATE "C")
            FROM pg_index i JOIN pg_class idx ON idx.oid=i.indexrelid WHERE i.indrelid=c.oid) AS indexes,
           (SELECT json_agg(pg_get_triggerdef(oid) ORDER BY tgname COLLATE "C")
            FROM pg_trigger WHERE tgrelid=c.oid AND NOT tgisinternal) AS triggers
    FROM pg_class c JOIN domains n ON n.oid=c.relnamespace
    WHERE c.relkind IN ('r','p','v') AND NOT c.relispartition
)
SELECT json_build_object(
    'postgres',current_setting('server_version_num')::int / 10000,
    'migrations',(SELECT json_agg(json_build_array(version,script,checksum,success) ORDER BY version::int)
                  FROM platform_meta.flyway_schema_history WHERE version IS NOT NULL),
    'objects',(SELECT json_agg(to_jsonb(o)-'oid' ORDER BY domain COLLATE "C",name COLLATE "C") FROM objects o),
    'functions',(SELECT json_agg(json_build_array(nspname||'.'||proname,pg_get_function_identity_arguments(p.oid),
                    pg_get_function_result(p.oid),obj_description(p.oid,'pg_proc'))
                    ORDER BY nspname COLLATE "C",proname COLLATE "C",pg_get_function_identity_arguments(p.oid) COLLATE "C")
                 FROM pg_proc p JOIN domains d ON d.oid=p.pronamespace),
    'sequences',(SELECT json_agg(json_build_array(schemaname||'.'||sequencename,data_type,start_value,increment_by)
                      ORDER BY schemaname COLLATE "C",sequencename COLLATE "C")
                 FROM pg_sequences WHERE schemaname IN (SELECT nspname FROM domains))
);
"""

# 没有 COMMENT 的字段用业务释义补齐，已存在的数据库说明原样优先。
TABLE_NOTE = {
    "ops.audit_event": "审计事实，按发生时间分区",
    "ops.audit_scope": "审计事件发生时的目录和部门范围快照",
    "ops.ui_interaction": "页面交互记录，按发生时间分区",
    "platform_meta.flyway_schema_history": "Flyway 安装顺序、版本、脚本和校验结果",
    "portal.announcement_department": "公告与可见部门的关系",
    "portal.todo_desktop": "桌面待办连接身份与版本",
    "portal.approval_template": "通用审批流程定义及删除标记",
    "portal.approval_template_step": "审批模板中按顺序指定的审批人",
    "portal.approval_request": "一次审批申请及当前进度",
    "portal.approval_step": "提交时保留的各步审批人和实际决定",
    "portal.production_route": "生产路线及来源模板",
    "portal.production_node": "各路线的节点、顺序、位置和工艺参数",
    "portal.production_submission": "批次节点的单据、结论和受控附件引用",
    "portal.production_alarm": "设备仪表报警、触发读数与恢复记录",
    "portal.production_equipment": "按车间识别设备的基础配置",
    "portal.production_product": "产品名称、当前路线、负责人和版本",
    "portal.production_duty": "批次各节点的指定负责人",
    "portal.production_material": "本批计划领用的物料明细",
    "portal.production_job_event": "岗位办理及交接事件，区分现场发生与登记时间",
    "portal.production_delivery": "交接事件对应的实际物料、批号和数量",
    "portal.production_material_balance": "每项物料计划量、累计实收量与剩余量",
    "portal.production_issue_decision": "批次异常的历次处理决定",
}

# 同名字段在不同业务表含义不同时，优先按完整键解释。
FIELD_NOTE = {
    "portal.production_delivery.lot": "本次交接的物料批号",
    "portal.production_alarm.value": "触发时仪表示值",
    "portal.production_issue.assignee_id": "异常处理负责人",
    "portal.production_job_event.evidence_id": "岗位办理关联的单据记录",
    "portal.production_job_event.document_no": "办理凭据编号",
    "portal.production_material_balance.id": "计划物料行标识",
    "portal.production_batch.lead_id": "建批时指定的批次负责人",
    "portal.production_batch.author_name": "生产指令单制定人",
    "portal.production_batch.reviewer_name": "生产指令单 QA 审核人",
    "portal.approval_request.template_name": "发起时保留的流程名称",
    "portal.meeting_weekly_submission.rows": "本次提交时的周报行快照",
    "portal.meeting_item.confirmed_at": "会议事项确认时间",
    "portal.employee_todo.operation_id": "创建待办的幂等操作标识",
    "platform_meta.flyway_schema_history.description": "迁移说明",
    "platform_meta.flyway_schema_history.type": "迁移类型",
}
COLUMN_NOTE = dict(line.split(" ", 1) for line in """
ack_version 公告签收轮次
actor_id 操作人标识
anchor_id 翻页锚点标识
anchor_time 翻页锚点时间
announcement_id 公告标识
applicant_id 申请人标识
approver_id 审批人标识
approver_name 批准人姓名
article_topic 文库文章专题
assignee_id 经办人标识
attendee_id 参会记录标识
auth_version 授权版本
author_id 作者标识
author_name 作者姓名
available_bytes 可用空间，字节
base_revision 开始编辑时的版本
batch_id 生产批次标识
batch_no 生产批号
batch_quantity 生产批量
batch_unit 生产批量单位
batch_version 记录节点变动时的批次版本
blog_id 博文标识
body 正文
box_id 档案盒标识
byte_size 字节数
cancel_reason 取消原因
cancelled_at 取消时间
category 分类
changed_at 变更时间
changed_by 变更人标识
checked_at 核验时间
checksum Flyway 校验值
code 业务编码
collect_materials 是否收集会前材料
completed_at 完成时间
confirmed_at 确认时间
contact_email 联系邮箱
content 内容
content_format 内容格式
created_at 创建时间
created_by 创建人标识
creator_id 创建人标识
current_step 当前审批步骤
data 本行业务内容
decided_at 作出决定的时间
decided_by 决定人标识
decision 处理决定
decline_reason 拒绝参会原因
deleted 删除标记
deleted_at 删除时间
departed_at 离职时间
department_id 部门标识
department_ids 部门标识集合
department_name 部门名称
departure_id 离职记录标识
description 描述
details 详情
direction 报警方向
document_no 单据编号
document_type 单据类型
due_at 截止时间
dump_sha256 数据库备份文件 SHA-256
employee_name 员工姓名
employee_no 工号
enabled 启用标记
ends_at 计划结束时间
equipment 设备或罐号
error_code 失败代码
error_message 错误说明
estimated_rows 估计行数
event_id 关联事件标识
evidence_id 凭据标识
execution_time 迁移耗时，毫秒
expires_at 失效时间
extracted_version 发起人已提取的周报版本
feedback_id 反馈标识
file_count 文件数
filesystem_total_bytes 文件系统总大小，字节
finished_at 结束时间
folder_id 目录标识
givers 交出人员
id 记录标识
image_bytes 图片二进制内容
image_id 图片标识
image_key 图片引用键
installed_by 执行迁移的数据库账号
installed_on 迁移执行时间
installed_rank Flyway 安装顺序
instructions 申请填写说明
instrument 仪表或监测项目
invited_at 邀请时间
issue_id 批次异常标识
item_id 事项标识
job_title 岗位名称
kind 业务分类
lead_id 负责人标识
lease_token 任务租约标识
lease_until 租约截止时间
limit_value 报警限值
location 所在位置
login_session_id 登录会话标识
lot 批号
material_at 材料提交时间
material_id 物料行标识
material_types 会前材料类别
media_type 媒体类型
meeting_id 会议标识
message 提示信息
minutes_published_at 纪要发布时间
mobile_phone 手机号码
month_start 月份起始日
name 名称
node_key 路线内的节点键
node_name 节点名称
note 备注
object_count 存储对象数
object_id 存储对象标识
occurred_at 业务发生时间
operation_id 幂等操作标识
operation_key 操作关联键
operator_id 操作人标识
organization_name 组织名称
organizer_id 会议发起人标识
original_object_id 原始文件对象标识
owner_id 负责人标识
parameters 工艺参数
payload 材料内容
pdf_version_id 对应的 PDF 版本
person_id 岗位人员标识
pixels 图片内容
planned 计划数量
position 审批步骤顺序
post_id 帖子标识
previous_status 原状态
procedure_no 执行工艺规程编号
procedure_version 工艺规程版本号
product_id 产品标识
product_name 产品名称
qc_document_no 全检单据编号
qc_submission_id 全检凭据标识
quantity 实际交接数量
query_id 查询标识
read_at 已读时间
reason 原因
received 累计实收数量
receivers 接收人员
record_id 档案记录标识
record_no 执行批生产记录编号
recorded_at 系统登记时间
recorded_by 登记人标识
recorder_id 实际登记人标识
registered_by 登记人标识
remaining 计划量减累计实收量
replied_at 回复时间
reply 参会回复
report 汇报内容
reported_by 异常上报人标识
request_digest 请求内容摘要
request_id 请求标识
requester_id 发起人标识
requires_signature 是否需要签收
resolution 处理说明
resolved_at 恢复时间
resolved_by 恢复登记人标识
result 处理结果
result_id 操作结果标识
reviewer_name 审核人姓名
revision 修订版本
revision_id 修订记录标识
route_code 生产路线编码
row_count 行数
row_id 周报行标识
row_version 行版本
rows 数据行
run_id 执行记录标识
sampled_at 采样时间
saved_at 保存时间
scope 备份范围
script 迁移脚本名称
section 配置分区
seen_at 最近在线时间
seq 排序号
session_id 会话标识
session_version 会话版本
stage 生产阶段
started_at 开始时间
starts_at 计划开始时间
state 状态
subject 主题
submission_version 提交版本
submitted_at 提交时间
submitted_by 提交人标识
submitted_version 已提交版本
success 执行是否成功
supervisor_id 直属上级标识
table_count 表数
template_code 模板路线编码
template_id 模板标识
template_name 模板名称
title 标题
token_hash 凭据摘要
topic 主题
topics 议题
total_bytes 总字节数
track_follow_up 是否跟踪会后事项
type 类型
unit 计量单位
updated_at 更新时间
updated_by 更新人标识
urgent 是否紧急
user_id 账号标识
valid_until 有效截止时间
value 数值
verified_at 核验时间
version 版本
version_id 版本标识
version_no 版本号
view_day 浏览统计日
viewed_at 浏览时间
workbook 周报工作簿
workshop 生产车间
""".strip().splitlines())



def read_metadata(config: Path, psql: str) -> dict:
    """与 PlatformSetup 一致，只接受显式标注的本机隔离库。连接口令仅交给 psql 子进程。"""
    settings = json.loads(config.read_text(encoding="utf-8-sig"))
    url = re.fullmatch(r"jdbc:postgresql://(127\.0\.0\.1|localhost):(\d+)/(ims_platform_(?:dev|test|trial)[a-z0-9_]*)",
                       settings["IMS_PLATFORM_DB_URL"])
    if not url or str(settings["IMS_PLATFORM_ISOLATED"]).lower() != "true":
        raise SystemExit("请选择本机迁移完成的独立平台测试库。")
    host, port, database = url.groups()
    result = subprocess.run(
        [psql, "-X", "-qAt", "-w", "-v", "ON_ERROR_STOP=1", "-h", host, "-p", port,
         "-U", settings["IMS_PLATFORM_DB_USER"], "-d", database],
        env=dict(os.environ, PGCLIENTENCODING="UTF8", PGPASSWORD=settings["IMS_PLATFORM_DB_PASSWORD"],
                 PGOPTIONS="-c default_transaction_read_only=on"),
        text=True, encoding="utf-8", input=CATALOG, stdout=subprocess.PIPE, check=True)
    return json.loads(result.stdout)


def verify_history(history: list) -> None:
    """按 Flyway SQL 脚本的逐行 CRC32 算法核对仓库和已安装版本，忽略文件换行符差异。"""
    expected = []
    for file in sorted(MIGRATIONS.glob("V*__*.sql"), key=lambda p: int(p.name[1:].split("__")[0])):
        source = file.read_text(encoding="utf-8-sig").replace("\n", "")
        checksum = zlib.crc32(source.encode("utf-8"))
        if checksum >= 2**31:
            checksum -= 2**32
        expected.append([file.name[1:].split("__")[0], file.name, checksum, True])
    if expected != history:
        issues = [row[1] for row in expected if row not in history] + [row[1] for row in history if row not in expected]
        raise SystemExit(f"Flyway 版本、脚本或校验值与当前工作树不符，请先核对迁移。{issues[:8]}")


def inline(value: str) -> str:
    """SQL 和注释可能带竖线或换行，防止 Markdown 截断表格。"""
    return value.replace("\n", " ").replace("|", r"\|")


def code(value: str) -> str:
    """保留 SQL 表达式的原文。"""
    return "`" + value.replace("|", r"\|").replace("\n", " ") + "`"


def structure(entry: dict) -> list[str]:
    """按目录顺序列出一张逻辑表或视图。可空列与数据库默认值分别标示。"""
    name = entry["domain"] + "." + entry["name"]
    is_view = entry["kind"] == "v"
    description = entry["comment"] or TABLE_NOTE[name]
    lines = [f"### {name}", "", inline(description)]
    if entry["partkey"]:
        lines.extend(["", f"分区键为 {code(entry['partkey'])}。"])
    lines.extend(["", "| 序号 | 字段 | PostgreSQL 类型 | 允许空值 | 默认值或生成式 | 说明 |",
                  "| ---: | --- | --- | --- | --- | --- |"])
    for order, (column, typ, required, default, comment, identity, generated) in enumerate(entry["columns"], 1):
        nullable = "由视图决定" if is_view else ("否" if required else "是")
        if identity:
            default = "IDENTITY " + ("ALWAYS" if identity == "a" else "BY DEFAULT")
        if generated:
            default = "GENERATED ALWAYS AS " + default
        rule = code(default) if default is not None else "—"
        note = comment or FIELD_NOTE.get(name + "." + column) or COLUMN_NOTE[column]
        lines.append(f"| {order} | {code(column)} | {code(typ)} | {nullable} | {rule} | {inline(note)} |")
    if is_view:
        lines.extend(["", "```sql", entry["view_sql"].strip(), "```"])
    if entry["constraints"]:
        lines.extend(["", "**约束**", ""])
        for label, _, constraint in entry["constraints"]:
            lines.append(f"- {code(label)}　{code(constraint)}")
    for field, title in (("indexes", "索引"), ("triggers", "触发器")):
        if entry[field]:
            lines.extend(["", f"**{title}**", ""])
            lines.extend(f"- {code(item)}" for item in entry[field])
    return lines + [""]


def render(data: dict) -> str:
    """输出结构统计、按模式分组的字段及约束、函数签名、序列和版本清单。"""
    objects = data["objects"]
    versions = data["migrations"]
    schemas = sorted({r["domain"] for r in objects})
    lines = [
        "# 信息管理系统平台数据字典", "",
        f"PostgreSQL {data['postgres']} · Flyway V{versions[0][0]} 至 V{versions[-1][0]} · "
        f"{len(versions)} 项版本迁移 · {len(schemas)} 个模式", "",
        "从 [平台数据库设计](platform-database.md) 进入业务关系说明。"
        "本文由 [目录导出脚本](../../scripts/platform/export_platform_schema.py) 生成，更新源代码后再生成。", "",
        "统计包含 Flyway 历史表。分区表只统计父表，子分区及其复制的索引和触发器不重复计数。"
        "视图列单独统计。索引含主键和唯一约束对应的索引。触发器排除 PostgreSQL 内部实现。", "",
        "字段说明优先使用数据库注释，缺失处由导出脚本的中文释义补齐。默认值栏的短横线表示未声明默认表达式。"
        "约束和索引来自 PostgreSQL 目录，不能代替可执行的迁移文件。", "",
        "| 模式 | 逻辑表 | 表字段 | 视图 | 视图列 | 约束 | 索引 | 触发器 | 函数 |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"
    ]
    for schema in schemas + [None]:
        rows = [r for r in objects if not schema or r["domain"] == schema]
        tables = [r for r in rows if r["kind"] != "v"]
        views = [r for r in rows if r["kind"] == "v"]
        label = f"[{schema}](#{schema})" if schema else "合计"
        counts = [len(tables), sum(len(r["columns"]) for r in tables),
                  len(views), sum(len(r["columns"]) for r in views),
                  *(sum(len(r[k] or []) for r in rows) for k in ["constraints", "indexes", "triggers"]),
                  sum(1 for f in data["functions"] if not schema or f[0].startswith(schema + "."))]
        lines.append("| " + label + " | " + " | ".join(map(str, counts)) + " |")
    for schema in schemas:
        lines.extend(["", f"## {schema}", ""])
        for entry in objects:
            if entry["domain"] == schema:
                lines.extend(structure(entry))
    lines.extend(["## 函数和序列", "", "下表列出函数签名和返回类型。授权判断、状态校验和触发器的实现见对应版本迁移。",
                  "", "| 函数 | 返回 | 数据库注释 |", "| --- | --- | --- |"])
    for name, args, result, note in data["functions"]:
        lines.append(f"| {code(name + '(' + args + ')')} | {code(result)} | {inline(note) if note else '—'} |")
    lines.append("")
    for name, typ, start, increment in data["sequences"]:
        lines.append(f"- 序列 {code(name)}，类型 {code(typ)}，起点 {start}，步长 {increment}。")
    lines.extend(["", "## 已核对的迁移", "", "迁移按版本排序。只列已与仓库 SQL 文件名、版本号和校验值核对一致的版本迁移。",
                  "", "| 版本 | 脚本 | Flyway 校验值 |", "| --- | --- | ---: |"])
    for version, file, checksum, _ in versions:
        lines.append(f"| V{version} | [{file}](../../backend/src/main/resources/db/platform/{file}) | {checksum} |")
    return "\n".join(lines).strip() + "\n"


def main() -> None:
    """缺省重建字典，--check 仅比对文件，不写数据库或文档。"""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, required=True, help="独立测试环境的私有配置文件")
    parser.add_argument("--psql", default="psql", help="psql 可执行文件")
    parser.add_argument("--check", action="store_true", help="比对已提交字典")
    args = parser.parse_args()
    data = read_metadata(args.config, args.psql)
    verify_history(data["migrations"])
    text = render(data)
    if args.check:
        if DOCUMENT.read_text(encoding="utf-8") != text:
            raise SystemExit("字典与当前目录元数据不一致，请检查差异。")
    else:
        DOCUMENT.write_text(text, encoding="utf-8", newline="\n")
    print(f"{DOCUMENT.name} · V{data['migrations'][-1][0]} · {len(data['objects'])} 个逻辑表及视图")


if __name__ == "__main__":
    main()
