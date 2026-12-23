<script setup lang="ts">
import { computed, inject, ref } from "vue";
import { api, dateTime, mutate, profile, query, type Page } from "./api";
import { canDiagnoseDrive } from "./roleAccess";
import DriveDeleteReason from "./DriveDeleteReason.vue";
import ConfirmedDateField from "../components/ConfirmedDateField.vue";

interface Item {
  id: string; name: string; location?: string; rowVersion: number; uploadedBy: string; folderId: string;
  currentVersion: { id: string; versionNo: number };
  canMove: boolean; canDelete: boolean; canFile: boolean; dueOn?: string;
}
interface Location { id: string; name: string; canUpload: boolean; zone: string }
interface Activity { name: string; occurredAt: string; action: string; reason?: string }
const labels = { MENU:"文件操作", DELETE:"删除", SUBMIT_FILING:"提交归档", MOVE:"移动文件", SET_DUE:"合同到期日", LOG:"操作记录" };
type Mode = keyof typeof labels;
const emit = defineEmits<{ refresh: []; detail:[id:string]; notice:[message:string] }>();
const ask = inject<(title: string) => Promise<string | null>>("askPassword")!;
const mode = ref<Mode>("MENU"), items = ref<Item[]>([]), busy = ref(false);
const note = ref(""), date = ref(""), error = ref(""), log = ref<Activity[]>([]);
const path = ref<Location[]>([]), folders = ref<Location[]>([]), target = computed(() => path.value.at(-1));
const owner = computed(() => items.value.length === 1 && items.value[0].uploadedBy === profile.value?.user.id);
const names: Record<string,string> = { PUBLISH:"发布", DOWNLOAD_DELIVERED:"下载", DOWNLOAD:"下载", EDIT:"编辑", RESTORE:"恢复", COLLABORATE:"协作设置", ...labels };

/** 按层选择目标，仍由每份文件的移动检查确认可见范围。 */
async function browse(trail: Location[]) {
  busy.value = true;
  error.value = "";
  try {
    const result: Location[] = [];
    for (let page = 1; ; page++) {
      const data = await api<Page<Location>>(`/drive/folders?${query({ parentId: trail.at(-1)?.id, page, pageSize:100 })}`);
      result.push(...data.items);
      if (!data.hasNext) break;
    }
    folders.value = result;
    path.value = trail;
  } catch (failure) { error.value = (failure as Error).message; }
  finally { busy.value = false; }
}

async function open(rows: Item[], action: Mode = "MENU") {
  items.value = [...rows];
  mode.value = action;
  error.value = note.value = "";
  date.value = rows[0]?.dueOn || "";
  if (action === "MOVE") await browse([]);
  if (action === "LOG") {
    busy.value = true;
    log.value = [];
    try { log.value = await api<Activity[]>(`/drive/documents/${rows[0].id}/activity`); }
    catch (failure) { error.value = (failure as Error).message; }
    finally { busy.value = false; }
  }
}

/** 每份沿用独立的权限、版本和操作号。中途失败保留尚未成功的项目，避免重复提交。 */
async function submit() {
  const action = mode.value;
  busy.value = true;
  error.value = "";
  const count = items.value.length;
  try {
    const checks = new Map<string,string>();
    if (action === "MOVE") {
      for (const item of items.value) {
        const result = await api<{ confirmationDigest: string }>(`/drive/documents/${item.id}/move-check?targetFolderId=${target.value!.id}`);
        checks.set(item.id,result.confirmationDigest);
      }
    }
    const password = await ask(`确认${labels[action]} · ${count} 份`);
    if (!password) return;
    for (const item of [...items.value]) {
      const url = "/drive/documents/" + item.id;
      if (action === "SUBMIT_FILING") {
        await mutate(url + "/filings","POST",{ versionId:item.currentVersion.id, destination:note.value },item.id,"DRIVE_COLLECTION",action,password);
      } else if (action === "SET_DUE") {
        await mutate(url + "/due","POST",{ dueOn:date.value || null },item.id,"DRIVE_COLLECTION",action,password);
      } else if (action === "MOVE") {
        await mutate(url + "/move","POST",{ reason:note.value, targetFolderId:target.value!.id, confirmationDigest:checks.get(item.id) },item.id,"DRIVE_DOCUMENT",action,password,item.rowVersion);
      } else if (action === "DELETE") {
        await mutate(url,"DELETE",{ reason:note.value },item.id,"DRIVE_DOCUMENT",action,password,item.rowVersion);
      }
      items.value.shift();
    }
    emit("notice",`${labels[action]}完成 · ${count} 份`);
  } catch (failure) {
    error.value = `已完成 ${count-items.value.length} 份，剩余 ${items.value.length} 份。\n${(failure as Error).message}`;
  } finally {
    if (count !== items.value.length) emit("refresh");
    busy.value = false;
  }
}
defineExpose({ open });
</script>

<template>
  <div v-if="items.length" class="action-shade" @click.self="!busy && (items = [])" @keydown.esc.stop="!busy && (items = [])">
    <form class="panel action-sheet" role="dialog" aria-modal="true" :aria-label="labels[mode]" @submit.prevent="submit">
      <h2>{{ labels[mode] }} · {{ items.length }} 份</h2>
      <div class="selection"><div v-for="row in items" :key="row.id">{{ row.location ? row.location + " / " : "" }}{{ row.name }} · V{{ row.currentVersion.versionNo }}</div></div>
      <template v-if="mode === 'MENU'">
        <button v-if="items.length === 1" type="button" class="secondary" @click="emit('detail',items[0].id); items = []">文件与版本</button>
        <a v-if="items.length === 1 && canDiagnoseDrive" class="secondary" :href="'#/diagnosis?type=DOCUMENT&resourceId=' + items[0].id">权限诊断</a>
        <button v-if="items.every(row => row.canFile)" type="button" class="secondary" @click="open(items,'SUBMIT_FILING')">提交归档</button>
        <button v-if="items.every(row => row.canMove)" type="button" class="secondary" @click="open(items,'MOVE')">移动文件</button>
        <button v-if="owner" type="button" class="secondary" @click="open(items,'SET_DUE')">设置合同到期日</button>
        <button v-if="owner" type="button" class="secondary" @click="open(items,'LOG')">操作记录</button>
        <button v-if="items.every(row => row.canDelete)" type="button" class="secondary danger" @click="open(items,'DELETE')">删除文件</button>
      </template>
      <template v-else-if="mode === 'LOG'">
        <p v-if="!log.length && !busy">暂无记录</p>
        <div v-for="(entry,index) in log" :key="index">{{ dateTime(entry.occurredAt) }} · {{ entry.name }} · {{ names[entry.action] || entry.action }}<span v-if="entry.reason"> · {{ entry.reason }}</span></div>
      </template>
      <template v-else-if="mode === 'SET_DUE'">
        <label>到期日期<ConfirmedDateField v-model="date" type="date" /></label>
        <p>到期前 30 天起在「到期提醒」中展示，清空可取消提醒。</p>
      </template>
      <DriveDeleteReason v-else-if="mode === 'DELETE'" v-model="note" :busy="busy" />
      <template v-else>
        <p v-if="mode === 'SUBMIT_FILING'">移交所选版本给发布部门档案员。原文件留在公盘，接收、核验和审批后完成归档。</p>
        <template v-if="mode === 'MOVE'">
          <div>目标目录 · {{ path.map(f => f.name).join(" / ") || "请选择" }}</div>
          <div class="selection">
            <button v-if="path.length" type="button" class="text-button" :disabled="busy" @click="browse(path.slice(0,-1))">上一级</button>
            <button v-for="folder in folders" :key="folder.id" type="button" class="text-button" :disabled="busy" @click="browse([...path,folder])">{{ folder.name }} ›</button>
          </div>
          <p v-if="target">{{ !target.canUpload ? "本层无上传权限" : target.zone === "DEPARTMENT_INTERNAL" ? "移入部门内部目录，按新目录授权访问。" : "移入共享目录，可能扩大到全公司可见。" }}</p>
        </template>
        <label>{{ mode === "SUBMIT_FILING" ? "拟归入的档案类别或档案盒" : "操作原因" }}
          <input v-model.trim="note" required :maxlength="mode === 'SUBMIT_FILING' ? 200 : 1000" :disabled="busy" />
        </label>
      </template>
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <footer>
        <button class="secondary" type="button" :disabled="busy" @click="items = []">{{ mode === "DELETE" ? "取消" : "关闭" }}</button>
        <button v-if="mode !== 'MENU' && mode !== 'LOG'" class="primary" :disabled="busy || (mode === 'DELETE' && !note) || (mode === 'MOVE' && !target?.canUpload)">{{ busy ? '正在处理…' : '确认' + labels[mode] }}</button>
      </footer>
    </form>
  </div>
</template>

<style scoped>
.action-shade {position:fixed; inset:0; background:#0e253855; display:grid; place-items:center; z-index:80}
.action-sheet {width:min(480px,94vw); padding:24px; display:grid; gap:12px; max-height:90vh; overflow:auto; overflow-wrap:anywhere}
.action-sheet :is(p,h2) {margin:0}
.action-sheet footer {display:flex; justify-content:end; gap:10px}
.selection {display:grid; gap:6px; background:var(--surface-muted); padding:12px; border-radius:10px; max-height:22vh; overflow:auto}
</style>
