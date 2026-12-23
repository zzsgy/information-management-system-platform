<script setup lang="ts">
import { computed } from "vue";
import { can } from "./api";
import { archiveSuperAdministrator } from "./roleAccess";

/** 离职预览与历史回执分别传入本次影响量和当前遗留量，办理权限在各自业务入口核对。 */
const props = defineProps<{ work: Record<string, number>; userId: string; departed?: boolean }>();
const approvalCount = computed(() => (props.work.currentApprovals ?? 0) + (props.work.laterApprovals ?? 0));
const archiveAccess = archiveSuperAdministrator.value && can("ARCHIVE.CONFIG_MANAGE");
</script>

<template>
  <section v-if="approvalCount || work.approvalTemplates || work.catalogDrafts || work.archivistRoles || work.pendingApprovals" class="related">
    <h3>{{ departed ? "当前仍需办理" : "请核对专项交接" }}</h3>
    <p v-if="work.pendingApprovals">档案审批需按组织职责改派，已完成的审批保留原记录。
      <a v-if="can('PLATFORM.DEPARTMENTS_MANAGE')" href="#/workflow?tab=attention">查看异常节点</a>
    </p>
    <p v-if="approvalCount">通用审批还有 {{ approvalCount }} 个未办节点，含当前及后续步骤。
      <a v-if="can('PLATFORM.APPROVAL_REASSIGN')" :href="'#/approval-handover?userId=' + userId">逐项改派</a>
      <span v-else>请联系有改派权限的人员。</span>
    </p>
    <p v-if="work.approvalTemplates">有 {{ work.approvalTemplates }} 个关联流程模板，修改仅对新申请生效。
      <a v-if="can('PLATFORM.APPROVAL_MANAGE_OWN') || can('PLATFORM.APPROVAL_MANAGE_ALL')" :href="'#/approval-admin?approverId=' + userId">核对可管理的模板</a>
      <span v-else>请联系流程管理员更换审批人。</span>
    </p>
    <p v-if="!departed && work.archivistRoles">请档案超级管理员先办理档案员交接，移交任职、待办及草稿。
      <a v-if="archiveAccess" href="#/personnel?tab=handover">办理档案交接</a>
    </p>
    <p v-if="work.catalogDrafts">仍有 {{ work.catalogDrafts }} 项更正草稿。停用或离职后可由档案超级管理员安排接管。
      <a v-if="departed && archiveAccess" :href="'#/draft-handover?userId=' + userId">办理草稿接管</a>
    </p>
  </section>
</template>

<style scoped>
.related { padding: 14px 16px; background: var(--surface-muted); border-radius: var(--radius-control); margin: 12px 0; }
.related h3 { font-size: 16px; margin: 0; }
.related p { margin: 6px 0 0; line-height: 1.7; }
.related a { color: var(--brand); text-underline-offset: 3px; }
</style>
