<script setup lang="ts">
import type { DepartmentChangePreview } from "./departmentChange";

defineProps<{
  /** 仅展示数量，避免在转岗办理中暴露业务内容。 */
  preview: DepartmentChangePreview;
  /** 更正资料时保留公司级角色，正式转岗则全部回收。 */
  correction?: boolean;
}>();
</script>

<template>
  <dl class="change-impact">
    <div>
      <dt>保留</dt>
      <dd>
        {{ correction ? `公司级角色 ${preview.companyRoles} 项，` : "" }}历史记录和本人实物归还责任（在借 {{ preview.counts.outstandingPhysicalLoans }} 件）
      </dd>
    </div>
    <div>
      <dt>回收</dt>
      <dd>
        {{ correction ? "部门角色" : "全部角色" }} {{ correction ? preview.counts.roles - preview.companyRoles : preview.counts.roles }} 项，
        个人权限 {{ preview.counts.personalPermissions }} 项，档案授权 {{ preview.counts.archiveGrants }} 项，公盘授权 {{ preview.counts.driveGrants }} 项
      </dd>
    </div>
    <div>
      <dt>终止</dt>
      <dd>受影响的在审申请 {{ preview.counts.pendingWorkflows }} 项，原登录会话失效</dd>
    </div>
    <div>
      <dt>待交接</dt>
      <dd v-if="preview.blockers.length" class="form-error" role="alert">{{ preview.blockers.join("；") }}</dd>
      <dd v-else>无待交接的档案员或审批职责</dd>
    </div>
    <div>
      <dt>后续授权</dt>
      <dd>{{ correction ? "按需补授新部门角色和个人权限" : "按批准依据重新配置新岗位角色和个人权限" }}</dd>
    </div>
  </dl>
</template>

<style scoped>
.change-impact {
  margin: 0;
  padding: 6px 14px;
  background: var(--surface-muted);
  border-radius: 9px;
  font-size: 14px;
  line-height: 1.65;
}
.change-impact > div {
  display: grid;
  grid-template-columns: 4.5em minmax(0, 1fr);
  gap: 10px;
  padding: 8px 0;
}
.change-impact > div + div {
  border-top: 1px solid var(--line);
}
dt {
  font-weight: 600;
}
dd {
  margin: 0;
}
</style>
