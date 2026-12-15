<script setup lang="ts">
import ConfirmedDateField from "../components/ConfirmedDateField.vue";
import { computed, inject, onMounted, ref } from "vue";
import { api, dateTime, mutate } from "./api";

interface ServiceConfiguration {
  id: string; slot: string; label: string; name: string; configured: boolean;
  rowVersion: number; identityVersion: number; departmentIds: string[]; fileCheckAllowed: boolean;
  validUntil: string | null; status: "ACTIVE" | "DISABLED"; source: string;
}
interface Check { name: string; ready: boolean; message: string; errorCode?: string }
interface ServiceDepartment { id: string; name: string; pendingDriveChecks: number }
const items = ref<ServiceConfiguration[]>([]), departments = ref<ServiceDepartment[]>([]);
const scanner = computed(() => items.value.find(item => item.slot === "DRIVE_SCANNER"));
const missing = computed(() => departments.value.filter(dept => !scanner.value?.departmentIds.includes(dept.id)));
const waiting = computed(() => departments.value.filter(dept => dept.pendingDriveChecks > 0));
const waitingCount = computed(() => waiting.value.reduce((count, dept) => count + dept.pendingDriveChecks, 0));
const busy = ref(false), error = ref(""), notice = ref("");
const checks = ref<Check[]>([]), checkRequest = ref("");
const selected = ref<ServiceConfiguration | null>(null), dialog = ref<HTMLDialogElement>();
const form = ref({name: "", departmentIds: [] as string[], validUntil: "", status: "ACTIVE" as "ACTIVE" | "DISABLED", reason: ""});
// 需要 IT 接手的部门放在最前面，其余保留原来的部门顺序。
const departmentOptions = computed(() => selected.value?.slot === "DRIVE_SCANNER"
  ? [...departments.value].sort((a, b) => b.pendingDriveChecks - a.pendingDriveChecks)
  : departments.value);
const askPassword = inject<(title: string) => Promise<string | null>>("askPassword")!;
const path = "/admin/operations/service-configurations";
async function load() {
  error.value = "";
  try {
    const result = await api<{items: ServiceConfiguration[]; departments: ServiceDepartment[]}>(path);
    items.value = result.items; departments.value = result.departments;
  } catch (failure) { error.value = (failure as Error).message; }
}
function edit(item: ServiceConfiguration, includeWaiting = false) {
  selected.value = item;
  const date = item.validUntil ? new Date(item.validUntil) : new Date(Date.now() + 365 * 86400000);
  const local = new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0,16);
  // 只预选当前启用的部门，避免已停用的隐藏选项导致整次保存失败。
  const ids = departments.value.filter(dept => item.departmentIds.includes(dept.id)
    || (includeWaiting && dept.pendingDriveChecks > 0)).map(dept => dept.id);
  form.value = {name: item.name, departmentIds: ids, validUntil: local, status: item.status, reason: ""};
  error.value = "";
  dialog.value?.showModal();
}
async function save() {
  const item = selected.value;
  if (!item) return;
  busy.value = true; error.value = "";
  try {
    const password = await askPassword(`确认${item.configured ? "修改" : "创建并绑定"}${item.label}授权`);
    if (password === null) return;
    await mutate(`${path}/${item.id}`, "PUT", {
      ...form.value, validUntil: new Date(form.value.validUntil).toISOString(), identityVersion: item.identityVersion,
    }, item.id, "SERVICE_BINDING", "CONFIGURE_SERVICE", password, item.rowVersion);
    dialog.value?.close(); selected.value = null;
    const resumesChecks = item.slot === "DRIVE_SCANNER" && form.value.status === "ACTIVE"
      && waiting.value.some(dept => form.value.departmentIds.includes(dept.id));
    notice.value = resumesChecks
      ? "公盘文件检测授权已保存。已覆盖部门的待检文件将重新核验，无需员工重新上传。"
      : "服务授权已保存并生效，运行环境检查结果见下方。";
    window.dispatchEvent(new Event("ims-service-config-changed"));
    await load(); await check();
  } catch (failure) { error.value = (failure as Error).message; }
  finally { busy.value = false; }
}
async function check() {
  busy.value = true; error.value = "";
  try {
    const result = await api<{checks: Check[]; requestId: string}>(path + "/check", {method: "POST"});
    checks.value = result.checks; checkRequest.value = result.requestId;
    window.dispatchEvent(new Event("ims-service-config-changed"));
  } catch (failure) { error.value = (failure as Error).message; }
  finally { busy.value = false; }
}
onMounted(load);
</script>
<template>
  <section class="panel management-settings-panel service-configuration">
    <header><div><h2>文件处理服务配置</h2><p class="muted">维护后台服务的部门范围、有效期和启停状态，保存后即时生效。</p></div>
      <div class="actions"><button class="secondary" :disabled="busy" @click="load">刷新配置</button><button class="primary" :disabled="busy" @click="check">检查运行环境</button></div>
    </header>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error && !selected" class="form-error" role="alert">{{ error }}</p>
    <div v-if="scanner && waiting.length" class="waiting-checks" role="status">
      <div>
        <strong>{{ waitingCount }} 份公盘文件在等待检测服务授权</strong>
        <p>{{ waiting.map(d => d.name + '（' + d.pendingDriveChecks + ' 份）').join('、') }}</p>
        <span>请核对这些部门的检测授权和有效期。文件已接收，员工无需重新上传。</span>
      </div>
      <button class="primary" :disabled="busy" @click="edit(scanner, true)">核对待检部门</button>
    </div>
    <div class="services-grid">
      <article v-for="item in items" :key="item.id">
        <div class="service-heading"><h3>{{ item.label }}</h3><span class="chip">{{ !item.configured ? '尚未配置' : item.status === 'DISABLED' ? '已停用' : item.validUntil && new Date(item.validUntil).getTime() <= Date.now() ? '已到期' : item.slot === 'DRIVE_SCANNER' && waiting.length ? '待核对授权' : '已配置' }}</span></div>
        <p>{{ item.configured ? item.name : '尚未绑定可用的服务身份' }}</p>
        <p class="muted">获准部门：{{ item.departmentIds.length }} 个 · 截止：{{ item.validUntil ? dateTime(item.validUntil) : '未设置' }}</p>
        <template v-if="item.slot === 'DRIVE_SCANNER'">
          <p v-if="item.configured && !item.fileCheckAllowed" class="form-error">当前服务缺少文件检测权限，请核对部门并重新保存授权。</p>
          <details v-if="missing.length" class="coverage">
            <summary>未覆盖 {{ missing.length }} 个启用部门</summary>
            <p>{{ missing.map(dept => dept.name).join('、') }}</p>
          </details>
          <p v-else class="muted">已选中当前全部启用部门</p>
          <p class="muted">部门内部默认允许本部门员工上传和下载。新设部门也要纳入文件检测范围。</p>
        </template>
        <p v-if="item.slot === 'OFFICE'" class="muted">此处维护服务授权；连接地址及密钥文件位置在上方“部署运行配置 → Office连接”维护。</p>
        <button class="secondary" :disabled="busy" @click="edit(item)">{{ item.configured ? '编辑授权 / 续期 / 停用' : '配置服务' }}</button>
      </article>
    </div>
    <ul v-if="checks.length" class="runtime-checks"><li v-for="item in checks" :key="item.name" :class="{failed: !item.ready}"><strong>{{ item.name }}：{{ item.ready ? '通过' : '未通过' }}</strong> — {{ item.message }} <span v-if="item.errorCode">（{{ item.errorCode }}）</span></li></ul>
    <p v-if="checkRequest" class="muted">检查请求编号：{{ checkRequest }}</p>
  </section>
  <dialog ref="dialog" class="flow-dialog" @close="selected = null">
    <form class="flow-dialog-shell" @submit.prevent="save">
      <header class="flow-dialog-header"><h2>{{ selected?.label }}授权配置</h2><button type="button" class="secondary" :disabled="busy" @click="dialog?.close()">关闭</button></header>
      <div class="flow-dialog-body service-form">
        <div v-if="selected?.slot === 'DRIVE_SCANNER'">
          <strong>授权公盘检测服务处理哪些部门的文件？</strong>
          <p>只影响文件检测，保留原有员工权限。勾选有待检文件的部门并保存，后台会继续处理。</p>
          <p v-if="form.status === 'DISABLED'" class="form-error">当前服务已停用。恢复检测还需将下方启停状态改为“启用”。</p>
        </div>
        <p v-else>只授予所选部门的后台处理权限，不会赋予员工查看或下载档案的权限。</p>
        <label>服务名称<input v-model="form.name" required maxlength="128" /></label>
        <fieldset>
          <legend>获准部门（已选 {{ form.departmentIds.length }} / {{ departments.length }}）</legend>
          <div class="actions">
            <button type="button" class="text-button" @click="form.departmentIds = departments.map(d => d.id)">选择当前全部部门</button>
            <button type="button" class="text-button" @click="form.departmentIds = []">清空选择</button>
          </div>
          <div class="department-options">
            <label v-for="dept in departmentOptions" :key="dept.id">
              <input v-model="form.departmentIds" type="checkbox" :value="dept.id" />
              <span>{{ dept.name }}</span>
              <strong v-if="selected?.slot === 'DRIVE_SCANNER' && dept.pendingDriveChecks" class="pending-count">{{ dept.pendingDriveChecks }} 份待检</strong>
            </label>
          </div>
        </fieldset>
        <label>授权截止时间<ConfirmedDateField v-model="form.validUntil" type="datetime-local" required /></label>
        <label>启停状态<select v-model="form.status"><option value="ACTIVE">启用</option><option value="DISABLED">停用</option></select></label>
        <label>配置原因<textarea v-model="form.reason" required maxlength="1000" rows="2" placeholder="说明本次创建、续期或调整的原因" /></label>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      </div>
      <footer class="flow-dialog-footer"><button class="primary" :disabled="busy || !form.departmentIds.length">保存并生效</button></footer>
    </form>
  </dialog>
</template>
<style scoped>
header, .service-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; }
.actions { display: flex; gap: 10px; flex-wrap: wrap; }
.waiting-checks { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 14px; background: var(--surface-muted); border-left: 3px solid var(--brand); padding: 14px 18px; margin: 14px 0; border-radius: 8px; }
.waiting-checks div { flex: 1 1 320px; overflow-wrap: anywhere; }
.waiting-checks p, .coverage p { margin: 6px 0; }
.pending-count, .coverage summary { color: var(--brand); }
.pending-count { font-size: 12px; white-space: nowrap; }
.coverage { margin: 10px 0; overflow-wrap: anywhere; }
.coverage summary { cursor: pointer; }
.services-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr)); gap: 16px; margin-top: 20px; }
.services-grid article { border: 1px solid var(--line); border-radius: 10px; padding: 20px; min-width: 0; }
h2, h3 { margin: 0; }
.service-form { display: grid; gap: 18px; }
.service-form label { display: grid; gap: 8px; }
.service-form fieldset { min-width: 0; border: 1px solid var(--line); border-radius: 8px; padding: 16px; }
.department-options {
  display: grid;
  grid-template-columns: repeat(2, minmax(0,1fr));
  gap: 6px;
  margin-top: 12px;
  max-height: 28vh;
  overflow-y: auto;
  padding: 2px;
}
.service-form .department-options > label {
  display: flex;
  align-items: center;
  flex-direction: row;
  justify-content: flex-start;
  min-width: 0;
  min-height: 38px;
  padding: 7px 8px;
  border-radius: 6px;
  border: 1px solid var(--line);
  margin: 0;
  font-size: 13px;
  cursor: pointer;
}
.department-options label:has(:checked) { background: var(--brand-soft); }
.department-options label:focus-within { outline: 2px solid var(--brand); }
.department-options label span { overflow-wrap: anywhere; }
.service-form .department-options input { flex: none; width: 15px; height: 15px; margin: 0; accent-color: var(--brand); }
.runtime-checks { padding-left: 22px; line-height: 1.8; }
.runtime-checks .failed { color: var(--danger); }
@media (max-width: 520px) { .department-options { grid-template-columns: minmax(0, 1fr); } }
</style>
