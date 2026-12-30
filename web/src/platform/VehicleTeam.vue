<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { api, query } from "./api";
import { saveOffice } from "./office";
import OfficeDialog from "./OfficeDialog.vue";
import { dutyNames, type Duty, type Team, type Person } from "./vehicleFlow";

/** 编辑时使用独立草稿，保存前不改变在途任职。 */
const props = defineProps<{ team: Team }>();
const emit = defineEmits<{ close: []; saved: [] }>();
const version = props.team.version;
const draft = ref([...(props.team.people || [])]);
const selected = ref<Duty>("ADMIN");
const hints: Record<Duty, string> = {
  ADMIN:
    "负责行政审批、直派及车辆记录更正和移除。没有在任车辆主管时，自动接手主管职责和待办。",
  SUPERVISOR:
    "办理派车、首次里程、收车核对及费用登记，维护保险与保养。空缺时由行政经理代办。",
  DRIVER: "办理指派给本人的出车检查、回厂登记和随车费用填写。",
};
/** 仅从已具备车辆访问权限的具名账号中选择。 */
const keyword = ref(""),
  error = ref(""),
  choices = ref<Person[]>([]),
  loading = ref(false);
const assigned = computed(() =>
  draft.value.filter((p) => p.duty === selected.value),
);
const candidates = computed(() =>
  choices.value.filter((c) => !assigned.value.some((a) => a.id === c.id)),
);
watch(
  keyword,
  (value, _, cleanup) => {
    let active = true;
    loading.value = true;
    choices.value = [];
    error.value = "";
    const timer = window.setTimeout(async () => {
      try {
        const data = await api<Person[]>(
          "/office/vehicle-team/candidates?" + query({ keyword: value.trim() }),
        );
        if (active) choices.value = data;
      } catch (e) {
        if (active) error.value = (e as Error).message;
      } finally {
        if (active) loading.value = false;
      }
    }, 200);
    cleanup(() => {
      active = false;
      window.clearTimeout(timer);
    });
  },
  { immediate: true },
);
/** 版本和岗位整体提交；多人岗位换人无需先撤掉最后一个办理人。 */
function save() {
  return saveOffice("/office/vehicle-team", {
    version,
    people: draft.value.map(({ id, duty }) => ({ id, duty })),
  });
}
</script>
<template>
  <OfficeDialog
    title="流程人员设置"
    action="保存设置"
    :save="save"
    @saved="emit('saved')"
    @close="emit('close')"
  >
    <section class="vehicle-team">
      <div class="roles">
        <button
          type="button"
          v-for="(name, key) in dutyNames"
          :key="key"
          :aria-pressed="selected === key"
          @click="
            selected = key;
            keyword = '';
          "
        >
          {{ name }} <b>{{ draft.filter((p) => p.duty === key).length }}</b>
        </button>
      </div>
      <p>{{ hints[selected] }}</p>
      <div class="assigned">
        <button
          v-for="p in assigned"
          type="button"
          :key="p.id"
          :class="{ inactive: !p.active }"
          :aria-label="'移除' + p.name + p.employeeNo"
          @click="draft = draft.filter((a) => a !== p)"
        >
          {{ p.name }} · {{ p.employeeNo }} {{ p.active ? "" : "已失效" }}　×
        </button>
        <span v-if="!assigned.length">尚未设置{{ dutyNames[selected] }}</span>
      </div>
      <label
        >添加{{ dutyNames[selected]
        }}<input
          v-model="keyword"
          type="search"
          maxlength="80"
          placeholder="搜索有车辆权限的姓名或工号"
          @keydown.enter.prevent
      /></label>
      <div class="pool">
        <p v-if="error" role="alert">{{ error }}</p>
        <p v-else-if="loading">正在查询…</p>
        <p v-else-if="!candidates.length">暂无可添加的账号，请更换搜索条件。</p>
        <button
          v-for="p in candidates"
          type="button"
          :key="p.id"
          @click="draft.push({ ...p, duty: selected, active: true })"
        >
          <span
            ><b>{{ p.name }}</b> · {{ p.employeeNo
            }}<small>{{ p.department }}</small></span
          ><span>＋ 添加</span>
        </button>
      </div>
      <p class="office-note">
        部门审批沿用公司部门负责人。相同岗位任一人办理即可，保存后未办事项同步转交。若更换在途司机，需重新关联司机账号。
      </p>
    </section>
  </OfficeDialog>
</template>
<style scoped>
.vehicle-team {
  display: grid;
  gap: 14px;
  min-width: 0;
}
.vehicle-team p,
.assigned {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-secondary);
}
.roles {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  background: var(--surface-muted);
  padding: 4px;
  border-radius: 10px;
}
.vehicle-team button {
  border: 0;
  background: transparent;
  color: inherit;
  padding: 9px 8px;
  border-radius: 7px;
  font-size: 14px;
  overflow-wrap: anywhere;
}
.roles button[aria-pressed="true"] {
  background: var(--surface);
  color: var(--brand);
  box-shadow: 0 1px 4px #0002;
  font-weight: 650;
}
.roles b {
  font-size: 12px;
}
.assigned {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.assigned button {
  background: var(--brand-soft);
  color: var(--brand);
}
.assigned button:is(:hover, .inactive) {
  color: var(--danger);
  background: var(--danger-soft);
}
.pool {
  max-height: 200px;
  overflow: auto;
  display: grid;
  gap: 4px;
}
.pool button {
  display: flex;
  justify-content: space-between;
  align-items: center;
  text-align: left;
}
.pool button:hover {
  background: var(--surface-muted);
}
.pool button span:last-child {
  color: var(--brand);
  white-space: nowrap;
}
.pool small {
  color: var(--text-secondary);
  display: block;
  margin-top: 4px;
}
@media (max-width: 540px) {
  .roles button {
    padding: 9px 3px;
    font-size: 12px;
  }
}
</style>
