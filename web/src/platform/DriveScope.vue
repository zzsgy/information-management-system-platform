<script setup lang="ts">
import { computed, inject, onMounted, ref } from "vue";
import { api, mutate } from "./api";

interface Rule { id: string; rowVersion: number; departmentId: string; path: string; mode: string | null; members: string | null }
interface Person { id: string; name: string; employeeNo: string; departmentId: string }
const props = defineProps<{ current?: string }>();
const emit = defineEmits<{ close: []; saved: [] }>();
const ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const folders = ref<Rule[]>([]), people = ref<Person[]>([]), selected = ref("");
const mode = ref("NORMAL"), members = ref<string[]>([]), search = ref("");
const error = ref(""), busy = ref(false);
const folder = computed(() => folders.value.find(item => item.id === selected.value));
const eligible = computed(() => people.value.filter(user => user.departmentId === folder.value?.departmentId));
const matches = computed(() => eligible.value.filter(user => (user.name + user.employeeNo).toLowerCase().includes(search.value.trim().toLowerCase())));

/** 转岗员工不再自动选中，保存受限模式至少保留一名本部门员工。 */
function choose() {
  const previous = folder.value?.members?.split(",") ?? [];
  members.value = eligible.value.filter(user => previous.includes(user.id)).map(user => user.id);
  mode.value = folder.value?.mode || "NORMAL";
  search.value = "";
}
onMounted(async () => {
  try {
    const data = await api<{ folders: Rule[]; people: Person[] }>("/drive/scopes");
    folders.value = data.folders;
    people.value = data.people;
    selected.value = folders.value.find(row => row.id === props.current)?.id ?? "";
    choose();
  } catch (failure) { error.value = (failure as Error).message; }
});
async function save() {
  if (!folder.value) return;
  const target = folder.value;
  const body = { mode: mode.value, members: mode.value === "NORMAL" ? [] : members.value };
  busy.value = true;
  error.value = "";
  try {
    const password = await ask(body.mode === "NORMAL" ? "解除本层限制，恢复上级和常规授权" : "确认修改目录及下级文件访问范围");
    if (!password) return;
    await mutate(`/drive/folders/${target.id}/scope`, "POST", body, target.id, "FOLDER", "SET_SCOPE", password, target.rowVersion);
    emit("saved");
  } catch (failure) { error.value = (failure as Error).message; }
  finally { busy.value = false; }
}
</script>

<template>
  <div class="scope-backdrop" @keydown.esc.stop="!busy && emit('close')">
    <form class="panel scope-editor" role="dialog" aria-modal="true" aria-label="目录访问范围" @submit.prevent="save">
      <h2>目录访问范围</h2>
      <label>部门内部目录
        <select v-model="selected" required @change="choose" :disabled="busy">
          <option value="">选择目录</option>
          <option v-for="row in folders" :key="row.id" :value="row.id">{{ row.mode ? "【受限】" : "" }}{{ row.path }}</option>
        </select>
      </label>
      <label>本层规则
        <select v-model="mode" :disabled="!folder || busy">
          <option value="NORMAL">普通 · 沿用现有授权</option>
          <option value="NAMED">指定人员 · 仅名单内人员按原权限访问</option>
          <option value="CONFIDENTIAL">机密 · 另关闭下载和在线编辑</option>
        </select>
      </label>
      <p class="muted">规则覆盖下级目录和新文件。多层名单取交集，管理员也须在名单内才能阅读。受限文件不能直接送交普通档案盒。</p>
      <template v-if="mode !== 'NORMAL'">
        <input v-model="search" placeholder="搜索本部门姓名或工号" aria-label="搜索员工" />
        <strong>已选 {{ members.length }} 人 · {{ eligible.filter(p => members.includes(p.id)).map(p => p.name).join("、") }}</strong>
        <div class="member-list">
          <label v-for="person in matches" :key="person.id">
            <input v-model="members" type="checkbox" :value="person.id" :disabled="busy" /> {{ person.name }} · {{ person.employeeNo }}
          </label>
          <p v-if="!matches.length">没有匹配的在职员工</p>
        </div>
      </template>
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <footer>
        <button type="button" class="secondary" :disabled="busy" @click="emit('close')">取消</button>
        <button class="primary" :disabled="busy || !folder || (mode !== 'NORMAL' && !members.length)">确认保存</button>
      </footer>
    </form>
  </div>
</template>

<style scoped>
.scope-backdrop { position:fixed; inset:0; z-index:80; background:#0e253855; display:grid; place-items:center; }
.scope-editor { width:min(540px,94vw); max-height:90vh; overflow:auto; padding:24px; display:grid; gap:14px; grid-template-columns:minmax(0,1fr); }
.scope-editor :is(h2,p){margin:0}
.scope-editor select {width:100%}
.member-list { max-height:28vh; overflow:auto; border:1px solid var(--line); border-radius:10px; }
.member-list label {display:flex; flex-direction:row; align-items:center; gap:10px; padding:8px 12px; margin:0}
.member-list input {width:16px;height:16px}
.scope-editor footer {display:flex; justify-content:end; gap:10px}
</style>
