<script setup lang="ts">
import { computed, inject, onMounted, ref, watch } from "vue";
import { api, can, mutate } from "./api";
import { archiveSuperAdministrator } from "./roleAccess";
import { portalParams } from "./portal";
import HolderList from "./HolderList.vue";

interface Duty {
  id: string;
  code: string;
  name: string;
  holders: number;
  principal: string | null;
  principalId: string | null;
  alternate: string | null;
  alternateId: string | null;
}
const props = defineProps<{ duties: Duty[]; attention: number }>();
const emit = defineEmits<{ refresh: [] }>();
const askPassword = inject<(title: string) => Promise<string | null>>("askPassword")!;
const inform = inject<(message: string) => void>("inform")!;
const requested = portalParams().get("duty");
const filter = ref(requested === "vacant" ? "vacant" : "");
const keyword = ref("");
const selected = ref<Duty>();
const error = ref("");
const busy = ref(false);
const showIT = ref(requested === "IT_ADMIN");
const canArchive = computed(() => archiveSuperAdministrator.value && can("ARCHIVE.CONFIG_MANAGE"));
const queues = [
  { visible: can("PLATFORM.APPROVAL_REASSIGN"), name: "通用审批改派", route: "approval-handover", api: "/admin/approvals/handovers" },
  { visible: canArchive.value, name: "遗留草稿接管", route: "draft-handover", api: "/admin/archive/draft-handovers" },
].filter(item => item.visible);
const counts = ref<Record<string, number | null>>({});
const visible = computed(() => props.duties.filter(item =>
  item.name.includes(keyword.value.trim()) && (!filter.value ||
    (filter.value === "vacant" ? !item.holders : !item.principal || !item.alternate))));
function choose(slot: "principal" | "alternate", person?: { id: string; name: string; employeeNo: string }) {
  const duty = selected.value!;
  duty[slot] = person ? person.name + " · " + person.employeeNo : null;
  duty[slot === "principal" ? "principalId" : "alternateId"] = person?.id ?? null;
  error.value = "";
}
async function save() {
  const duty = selected.value!;
  if (duty.alternateId && (!duty.principalId || duty.principalId === duty.alternateId)) {
    error.value = "请先指定主办人，备份人员须与主办人不同";
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    const password = await askPassword("确认更新「" + duty.name + "」的主办和备份人员，现有授权保持不变。");
    if (!password) return;
    await mutate("/admin/duties/" + duty.id + "/contacts", "PUT",
      { principal: duty.principalId, alternate: duty.alternateId }, duty.id, "COLLECTION", "SET_DUTY_CONTACTS", password);
    selected.value = undefined;
    inform("分工已更新");
    emit("refresh");
  } catch (failure) {
    error.value = (failure as Error).message;
  } finally {
    busy.value = false;
  }
}
async function refreshQueues() {
  await Promise.all(queues.map(async item => {
    try {
      counts.value[item.route] = (await api<{ total: number }>(item.api + "?scope=attention&page=1&pageSize=1")).total;
    } catch {
      counts.value[item.route] = null;
    }
  }));
}
onMounted(() => {
  const found = props.duties.find(item => item.code === requested);
  if (found) selected.value = { ...found };
  void refreshQueues();
});
watch(() => props.duties, () => { selected.value = undefined; void refreshQueues(); });
</script>
<template>
  <section class="panel coverage">
    <header><h2>待交接事项</h2><a href="#/personnel?tab=departure">员工离职与历史档案</a></header>
    <div class="queues">
      <a href="#/workflow?tab=attention">档案审批改派 <strong>{{ attention }}</strong></a>
      <div v-for="item in queues" :key="item.route">
        <a :href="'#/' + item.route">{{ item.name }} <strong>{{ counts[item.route] === null ? "读取失败" : counts[item.route] ?? "…" }}</strong></a>
        <a :href="'#/' + item.route + '?scope=history'">交接记录</a>
      </div>
    </div>
  </section>
  <section v-if="showIT" class="panel">
    <header><h2>IT 管理员</h2><button class="text-button" @click="showIT = false">收起</button></header>
    <HolderList duty="IT_ADMIN" />
  </section>
  <section class="panel coverage">
    <header><h2>业务职责分工</h2><a href="#/roles?view=assign">人员授权</a></header>
    <p class="muted">从已有办理权限的非 IT 员工中指定主办人和备份人员。分工不会新增或撤销权限。点击姓名可核对当前权限。</p>
    <div class="toolbar">
      <input v-model="keyword" type="search" aria-label="搜索业务职责" placeholder="搜索业务职责" />
      <select v-model="filter" aria-label="分工状态">
        <option value="">全部职责</option><option value="vacant">无非 IT 办理人</option><option value="incomplete">分工待补全</option>
      </select>
      <button class="text-button" @click="showIT = !showIT">{{ showIT ? "收起" : "查看" }} IT 管理员名单</button>
    </div>
    <div class="duty grid muted" aria-hidden="true"><span>业务职责</span><span>有效人数</span><span>主办人</span><span>备份人员</span><span>操作</span></div>
    <article v-for="row in visible" :key="row.code">
      <div class="grid">
        <strong>{{ row.name }}</strong>
        <span :class="{ missing: !row.holders }">{{ row.holders === 1 ? "仅 1 人" : row.holders + " 人" }}</span>
        <span><small>主办　</small>{{ row.principal || "未指定" }}</span>
        <span><small>备份　</small>{{ row.alternate || "未指定" }}</span>
        <button v-if="row.holders" class="text-button" :disabled="busy" @click="selected = selected?.id === row.id ? undefined : { ...row }; error = ''">
          {{ selected?.id === row.id ? "收起" : "名单与分工" }}
        </button>
        <a v-else href="#/roles?view=assign">去授权</a>
      </div>
      <section v-if="selected && selected.id === row.id && row.holders" class="editor">
        <HolderList :duty="row.code" assignable @choose="choose" />
        <div class="toolbar">
          <span>主办　{{ selected.principal || "未指定" }}</span>
          <button v-if="selected.principal" class="text-button" @click="choose('principal')">清除主办</button>
          <span>备份　{{ selected.alternate || "未指定" }}</span>
          <button v-if="selected.alternate" class="text-button" @click="choose('alternate')">清除备份</button>
          <button class="primary" :disabled="busy || (selected.principalId === row.principalId && selected.alternateId === row.alternateId)" @click="save">保存分工</button>
        </div>
        <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      </section>
    </article>
    <p v-if="!visible.length" class="muted">没有符合条件的职责</p>
  </section>
</template>
<style scoped>
.panel { min-width: 0; padding: 20px 24px; margin: 0; }
.panel header { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px; }
.panel h2 { font-size: 17px; margin: 0; }
.panel a { color: var(--brand); text-decoration: none; }
.panel a:hover { text-decoration: underline; }
.panel .muted { margin: 10px 0; line-height: 1.7; }
.panel .toolbar { padding: 0; margin: 14px 0; }
.queues strong { padding: 2px 8px; margin-left: 6px; color: var(--brand); border-radius: 6px; background: var(--surface); }
.queues { display: flex; flex-wrap: wrap; gap: 14px; margin-top: 16px; }
.queues > * { flex: 1 1 225px; display: flex; flex-wrap: wrap; align-items: center; gap: 6px; justify-content: space-between; background: var(--surface-muted); border-radius: 10px; padding: 16px; }
.grid { display: grid; grid-template-columns: minmax(180px,2fr) repeat(3,minmax(100px,1fr)) 100px; gap: 10px; align-items: center; padding: 12px 4px; overflow-wrap: anywhere; }
article { border-top: 1px solid var(--line); }
.grid small { display: none; }
.grid span { line-height: 1.6; }
.missing { color: var(--danger); }
.editor { padding-bottom: 18px; }
.toolbar { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.toolbar :is(input,select) { width: min(240px,100%); flex: 0 0 auto; }
@media (max-width: 580px) {
  .toolbar :is(input,select) { width: 100%; }
}
@media(max-width:1100px) {
  .panel { padding: 16px; }
  .grid { grid-template-columns: 1fr 1fr; }
  .grid small { display: inline; }
  .duty { display: none; }
}
</style>
