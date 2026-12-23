<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { api, query, type Page, type User } from "./api";
import { folderZones } from "./driveUpload";
import { portalParams } from "./portal";
import EmptyState from "./EmptyState.vue";

type Person = Pick<User, "id" | "name" | "employeeNo">;
type Action = "VIEW" | "DOWNLOAD" | "EDIT" | "UPLOAD";
type Result = Person & { department: string } & Record<Action, { allowed: boolean; reason: string }>;
interface Resource {
  id: string;
  name: string;
  zone: string;
  department?: string;
  parent?: string;
}
interface List<T> {
  items: T[];
  hasNext: boolean;
}

const entry = portalParams();
const type = ref(entry.get("type") === "FOLDER" ? "FOLDER" : "DOCUMENT");
const resourceId = ref(entry.get("resourceId") || "");
const resourceName = ref("");
const resourceQuery = ref("");
const resources = ref<List<Resource>>();
const employeeQuery = ref("");
const candidates = ref<Page<{selector: Person}>>();
const employee = ref<Person>();
const single = ref(entry.has("userId"));
const peopleFilter = ref("");
const rows = ref<List<Result>>();
const resourcePage = ref(1);
const peoplePage = ref(1);
const busy = ref(false);
const error = ref("");
const labels = { VIEW: "查看", DOWNLOAD: "下载", UPLOAD: "上传", EDIT: "编辑" };
const actions = computed<Action[]>(() => ["VIEW", "DOWNLOAD", type.value === "FOLDER" ? "UPLOAD" : "EDIT"]);

/** 同一时间只处理一次选人、选资源或名单翻页。 */
async function run(load: () => Promise<void>) {
  busy.value = true;
  error.value = "";
  try {
    await load();
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function resetResource() {
  resourceId.value = "";
  resourceName.value = "";
  resources.value = undefined;
  rows.value = undefined;
  peopleFilter.value = "";
}
/** 查找结果由公盘过滤访问范围，不向管理员展示被限制的目录名。 */
function searchResources(page = 1) {
  resetResource();
  return run(async () => {
    resourcePage.value = page;
    resources.value = await api(`/admin/drive-diagnosis?${query({ type: type.value, keyword: resourceQuery.value, page })}`);
  });
}
async function inspect(page = 1) {
  rows.value = undefined;
  if (!resourceId.value || (single.value && !employee.value)) return;
  peoplePage.value = page;
  const data = await api<List<Result> & { name: string }>(`/admin/drive-diagnosis?${query({
    type: type.value, resourceId: resourceId.value, page, userId: single.value ? employee.value?.id : undefined,
    keyword: single.value ? undefined : peopleFilter.value,
  })}`);
  resourceName.value = data.name;
  rows.value = data;
}
function selectResource(item: Resource) {
  resourceId.value = item.id;
  resourceName.value = item.name;
  resources.value = undefined;
  return run(inspect);
}
function selectEmployee(person: Person) {
  employee.value = person;
  candidates.value = undefined;
  return run(inspect);
}
/** 同名人员按工号确认，选择器不取邮箱等账号管理字段。 */
function searchEmployees(page = 1) {
  rows.value = undefined;
  employee.value = undefined;
  candidates.value = undefined;
  return run(async () => {
    candidates.value = await api<Page<{selector: Person}>>(`/admin/users?${query({
      projection: "SELECTOR", purpose: "DRIVE_GRANT", keyword: employeeQuery.value, pageSize: 10, page,
    })}`);
    if (candidates.value.total === 1) {
      employee.value = candidates.value.items[0].selector;
      candidates.value = undefined;
      await inspect();
    }
  });
}
function switchMode(individual: boolean) {
  single.value = individual;
  peopleFilter.value = "";
  return run(inspect);
}
onMounted(() => run(async () => {
  if (single.value) {
    const id = encodeURIComponent(entry.get("userId")!);
    const { user } = await api<{user: Person & Pick<User, "status">}>(`/admin/users/${id}/effective-permissions`);
    if (user.status !== "ACTIVE") throw new Error("该员工已停用或离职，请选择在用账号。");
    employee.value = user;
  }
  if (resourceId.value) await inspect();
}));
</script>

<template>
  <section class="diagnosis">
    <header class="page-heading">
      <h1>公盘权限诊断</h1>
      <a class="secondary" href="#/drive">进入企业公盘</a>
    </header>
    <section class="panel picker">
      <form aria-label="查找公盘资源" @submit.prevent="searchResources()">
        <select v-model="type" aria-label="资源类型" :disabled="busy" @change="resetResource">
          <option value="DOCUMENT">文件</option>
          <option value="FOLDER">目录</option>
        </select>
        <input v-model.trim="resourceQuery" :disabled="busy" type="search" aria-label="资源名称" maxlength="200"
          :placeholder="type === 'FOLDER' ? '输入目录名称' : '输入文件名称'" @input="resetResource" />
        <button class="primary" :disabled="busy">查找资源</button>
      </form>
      <template v-if="resources">
        <div class="choices">
          <button v-for="item in resources.items" :key="item.id" :disabled="busy" @click="selectResource(item)">
            <strong>{{ item.name }}</strong>
            <small>{{ [folderZones[item.zone], item.department, item.parent].filter(Boolean).join(" · ") }}</small>
          </button>
        </div>
        <EmptyState v-if="!resources.items.length" title="没有找到可查看的资源" icon="search" />
        <div v-if="resourcePage > 1 || resources.hasNext" class="list-pagination">
          <button class="secondary" :disabled="busy || resourcePage === 1" @click="searchResources(resourcePage - 1)">上一页</button>
          第 {{ resourcePage }} 页
          <button class="secondary" :disabled="busy || !resources.hasNext" @click="searchResources(resourcePage + 1)">下一页</button>
        </div>
      </template>
      <div v-if="resourceName" class="selection">
        <strong>{{ type === "FOLDER" ? "目录" : "文件" }} · {{ resourceName }}</strong>
        <button class="text-button" :disabled="busy" @click="searchResources(resourcePage)">更换资源</button>
      </div>
      <p v-else-if="!resources" class="muted">只能诊断本人有权查看的文件和目录，提交空关键词可浏览可见资源。</p>
    </section>

    <section class="panel results">
      <nav class="module-tabs" aria-label="诊断方式">
        <button :class="{ active: !single }" :aria-pressed="!single" :disabled="busy" @click="switchMode(false)">可查看人员</button>
        <button :class="{ active: single }" :aria-pressed="single" :disabled="busy" @click="switchMode(true)">按员工核对</button>
      </nav>
      <template v-if="single">
        <div v-if="employee" class="selection">
          <strong>{{ employee.name }} · {{ employee.employeeNo }}</strong>
          <a class="text-button" :href="'#/roles?view=effective&userId=' + employee.id">查看全部权限</a>
          <button class="text-button" :disabled="busy" @click="employee = undefined; rows = undefined; employeeQuery = ''">更换员工</button>
        </div>
        <form v-else aria-label="查找员工" @submit.prevent="searchEmployees()">
          <input v-model.trim="employeeQuery" type="search" placeholder="输入姓名或工号" maxlength="200" aria-label="员工姓名或工号"
            :disabled="busy" @input="candidates = undefined" />
          <button class="secondary" :disabled="busy">查找员工</button>
        </form>
        <template v-if="candidates">
          <div class="choices">
            <button v-for="{ selector } in candidates.items" :key="selector.id" :disabled="busy" @click="selectEmployee(selector)">
              {{ selector.name }} · {{ selector.employeeNo }}
            </button>
          </div>
          <p v-if="!candidates.items.length" class="muted">未找到在用账号。</p>
          <div v-if="candidates.total > candidates.pageSize" class="list-pagination">
            <button class="secondary" :disabled="busy || candidates.page === 1" @click="searchEmployees(candidates.page - 1)">上一页</button>
            第 {{ candidates.page }} 页
            <button class="secondary" :disabled="busy || !candidates.hasNext" @click="searchEmployees(candidates.page + 1)">下一页</button>
          </div>
        </template>
      </template>
      <form v-else-if="resourceId" aria-label="筛选可查看人员" @submit.prevent="run(inspect)">
        <input v-model.trim="peopleFilter" type="search" aria-label="筛选姓名、工号或部门" placeholder="姓名、工号或部门"
          :disabled="busy" maxlength="200" @input="rows = undefined" />
        <button class="secondary" :disabled="busy">筛选名单</button>
      </form>
      <p v-if="busy" role="status" class="muted">正在核对…</p>
      <p v-else-if="error" role="alert" class="form-error">{{ error }}</p>
      <EmptyState v-else-if="!resourceId && !resources" title="请先选择文件或目录" icon="search" />
      <template v-else-if="rows">
        <div v-if="rows.items.length" class="table-scroll">
          <table>
            <thead><tr><th>员工 / 工号</th><th>所属部门</th><th v-for="key in actions" :key="key">{{ labels[key] }}</th></tr></thead>
            <tbody>
              <tr v-for="person in rows.items" :key="person.id">
                <td><strong>{{ person.name }}</strong><small>{{ person.employeeNo }}</small></td>
                <td>{{ person.department }}</td>
                <td v-for="key in actions" :key="key">
                  <span class="status-badge" :class="{ inactive: !person[key].allowed }">{{ person[key].allowed ? "允许" : "不允许" }}</span>
                  <small>{{ person[key].reason }}</small>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <EmptyState v-else :title="single ? '该员工当前不在在用账号中' : '没有匹配的可查看人员'" icon="people" />
        <div v-if="peoplePage > 1 || rows.hasNext" class="list-pagination">
          <button class="secondary" :disabled="busy || peoplePage === 1" @click="run(() => inspect(peoplePage - 1))">上一页</button>
          第 {{ peoplePage }} 页
          <button class="secondary" :disabled="busy || !rows.hasNext" @click="run(() => inspect(peoplePage + 1))">下一页</button>
        </div>
        <p class="muted">结果反映当前资源的操作权限。目录内的文件可能另有个人授权或禁止记录。</p>
      </template>
    </section>
  </section>
</template>

<style scoped>
.diagnosis { display: grid; gap: 18px; width: min(100%, 1320px); min-width: 0; margin: 0 auto; }
.diagnosis .page-heading, .diagnosis p, .diagnosis .panel, .diagnosis .module-tabs { margin: 0; }
.diagnosis .panel { padding: clamp(14px, 2vw, 24px); display: grid; gap: 16px; min-width: 0; }
.diagnosis form, .selection { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.diagnosis form input { flex: 1 1 220px; min-width: 0; }
.diagnosis form select { width: 100px; }
.choices { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,260px),1fr)); gap: 8px; }
.choices button, .selection { background: var(--surface-muted); padding: 12px 16px; border-radius: 8px; text-align: left; overflow-wrap: anywhere; }
.choices button { display: grid; gap: 5px; border: 1px solid transparent; color: var(--ink); }
.choices button:hover { border-color: var(--brand); }
.selection strong { flex: 1 1 200px; }
.diagnosis a { text-decoration: none; }
.diagnosis small, .diagnosis .muted { color: var(--text-secondary); font-size: 13px; line-height: 1.6; }
.results table { min-width: 690px; table-layout: fixed; white-space: normal; overflow-wrap: anywhere; }
.results .table-scroll { min-width: 0; }
.results .status-badge:not(.inactive) { background: var(--brand-soft); color: var(--brand); }
</style>
