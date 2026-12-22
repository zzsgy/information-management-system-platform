<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { api, can } from "./api";
import { partyFile, saveOffice } from "./office";
import OfficePicker from "./OfficePicker.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 支委按分组、顺序展示。旧位置仅在同一版本中引用原图。 */
interface Officer {
  position?: number;
  memberId?: string;
  team: string;
  name: string;
  duty: string;
  photo?: boolean;
}
interface Branch {
  name: string;
  summary: string;
  version: number;
  officers: Officer[];
}
interface Draft extends Officer {
  key: string;
  replacement?: string;
}
const branch = ref<Branch>(),
  editing = ref(false),
  error = ref("");
const name = ref(""),
  summary = ref(""),
  members = ref<Draft[]>([]),
  reading = ref(false),
  issue = ref("");
const manager = computed(() => can("PLATFORM.PARTY_BRANCH_MANAGE"));
const teams = computed(() => {
  const groups = new Map<string, Officer[]>();
  for (const person of branch.value?.officers ?? []) {
    const group = groups.get(person.team) ?? [];
    group.push(person);
    groups.set(person.team, group);
  }
  return Array.from(groups.entries());
});
/** 每次进入时读取本支部当前版本。 */
async function load() {
  error.value = "";
  try {
    branch.value = await api<Branch>("/office/branch");
  } catch (e) {
    error.value = (e as Error).message;
  }
}
onMounted(load);
function edit() {
  if (!branch.value) return;
  name.value = branch.value.name;
  summary.value = branch.value.summary;
  members.value = branch.value.officers.map((row) => ({
    ...row,
    key: crypto.randomUUID(),
  }));
  issue.value = "";
  editing.value = true;
}
function add() {
  members.value.push({
    team: members.value.at(-1)?.team ?? "支部委员会",
    name: "",
    duty: "",
    key: crypto.randomUUID(),
  });
}
function photo(row: Officer) {
  return (
    "/api/v1/office/branch/" + branch.value?.version + "/photos/" + row.position
  );
}
function move(index: number) {
  const row = members.value.splice(index, 1)[0]!;
  members.value.splice(index - 1, 0, row);
}
/** 可预览待上传照片，文件名和本地路径不进入资料。 */
async function change(row: Draft, event: Event) {
  const input = event.target as HTMLInputElement,
    file = input.files?.[0];
  if (!file) return;
  reading.value = true;
  issue.value = "";
  try {
    if (!["image/png", "image/jpeg"].includes(file.type))
      throw new Error("请选择 JPG 或 PNG 照片");
    row.replacement = await partyFile(file, 2);
  } catch (e) {
    issue.value = (e as Error).message;
  } finally {
    reading.value = false;
    input.value = "";
  }
}
/** 全部岗位在一个版本内保存，未替换的照片不重复上传。 */
async function save() {
  if (reading.value) throw new Error("照片读取中，请稍候。");
  if (
    members.value.reduce(
      (total, row) => total + (row.replacement?.length ?? 0),
      0,
    ) >
    Math.ceil((8 * 1024 * 1024) / 3) * 4
  )
    throw new Error("本次更换照片合计超过 8 MB，请分次保存。");
  await saveOffice("/office/branch", {
    version: branch.value!.version,
    name: name.value,
    summary: summary.value,
    officers: members.value.map((row) => ({
      name: row.name,
      duty: row.duty,
      team: row.team,
      position: row.position,
      memberId: row.memberId,
      photo: row.replacement,
    })),
  });
}
</script>

<template>
  <section class="branch-page">
    <header class="page-heading">
      <div>
        <div class="eyebrow">党建工作</div>
        <h1>支部概况</h1>
      </div>
      <button v-if="manager && branch" class="primary" @click="edit">
        编辑支部信息
      </button>
    </header>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <template v-else-if="branch">
      <section class="panel introduction">
        <div class="flag"><Icon name="flag" :size="27" /></div>
        <div>
          <h2>{{ branch.name || "尚未填写支部名称" }}</h2>
          <p>
            {{
              branch.summary ||
              (manager
                ? "请通过「编辑支部信息」填写简介，并设置支委会成员和职务。"
                : "暂未发布支部简介。")
            }}
          </p>
        </div>
      </section>
      <section class="panel structure">
        <h2>支委会组织架构</h2>
        <p v-if="!teams.length">暂未设置支委会成员</p>
        <section v-for="[team, rows] in teams" :key="team" class="team">
          <h3>{{ team }}</h3>
          <div class="profiles">
            <article v-for="row in rows" :key="row.position">
              <img
                v-if="row.photo"
                :src="photo(row)"
                :alt="row.name + '的照片'"
              />
              <div v-else class="avatar">{{ row.name.slice(-1) }}</div>
              <div>
                <strong>{{ row.name }}</strong
                ><small>{{ row.duty }}</small>
              </div>
            </article>
          </div>
        </section>
      </section>
    </template>
    <OfficeDialog
      v-if="editing"
      title="编辑支部信息"
      action="保存支部信息"
      :save="save"
      @close="editing = false"
      @saved="
        editing = false;
        load();
      "
    >
      <label
        >支部名称<input v-model.trim="name" maxlength="100" required
      /></label>
      <label
        >支部简介<textarea
          v-model.trim="summary"
          rows="5"
          maxlength="6000"
          required
        />
      </label>
      <h3>支委会组织架构</h3>
      <small>同名分组集中展示。照片支持 JPG、PNG，单张不超过 2 MB。</small>
      <div v-for="(row, i) in members" :key="row.key" class="officer">
        <div class="portrait">
          <img
            v-if="row.replacement"
            :src="'data:image/jpeg;base64,' + row.replacement"
            alt="待保存照片"
          />
          <img v-else-if="row.photo" :src="photo(row)" alt="原照片" />
          <label class="upload"
            >{{ row.photo || row.replacement ? "更换照片" : "上传照片"
            }}<input
              type="file"
              accept="image/jpeg,image/png"
              :disabled="reading"
              @change="change(row, $event)"
          /></label>
          <button
            v-if="row.photo || row.replacement"
            type="button"
            class="text-button"
            @click="
              row.photo = false;
              row.position = undefined;
              row.replacement = undefined;
            "
          >
            清除照片
          </button>
        </div>
        <div class="info">
          <OfficePicker
            scope="branch"
            label="从支部党员中选择"
            @select="
              (p) => {
                if (row.memberId === p.memberId && row.name === p.name) return;
                row.name = p.name;
                row.memberId = p.memberId;
                row.photo = false;
                row.position = undefined;
                row.replacement = undefined;
              }
            "
          />
          <label
            >组织分组<input v-model.trim="row.team" required maxlength="80"
          /></label>
          <label
            >姓名<input
              v-model.trim="row.name"
              @input="row.memberId = undefined"
              required
              maxlength="64"
          /></label>
          <label
            >职务<input v-model.trim="row.duty" required maxlength="80"
          /></label>
          <div>
            <button v-if="i" type="button" class="text-button" @click="move(i)">
              上移
            </button>
            <button
              type="button"
              class="text-button"
              @click="members.splice(i, 1)"
            >
              移除成员
            </button>
          </div>
        </div>
      </div>
      <p v-if="issue" class="form-error" role="alert">{{ issue }}</p>
      <button
        type="button"
        class="secondary"
        :disabled="members.length >= 30"
        @click="add"
      >
        添加支委成员
      </button>
    </OfficeDialog>
  </section>
</template>

<style scoped>
.branch-page {
  width: 100%;
  min-width: 0;
  max-width: 1440px;
  margin-inline: auto;
  overflow-wrap: anywhere;
}
.branch-page .page-heading {
  flex-wrap: wrap;
  gap: 12px;
}
.branch-page .panel {
  padding: clamp(18px, 2vw, 32px);
  margin-bottom: 18px;
}
.introduction {
  display: flex;
  gap: 18px;
  align-items: flex-start;
  background: linear-gradient(110deg, var(--brand-soft), var(--surface) 72%);
}
.flag,
.avatar {
  flex: none;
  display: grid;
  place-items: center;
  color: var(--brand);
  border-radius: 14px;
  width: 54px;
  height: 54px;
  background: var(--surface);
}
h2,
h3,
p {
  margin: 0;
}
h2 {
  font-size: 19px;
}
.panel p {
  line-height: 1.95;
  white-space: pre-wrap;
  margin-top: 12px;
  max-width: 78em;
}
.team {
  border-top: 1px solid var(--line);
  margin-top: 22px;
  padding-top: 18px;
}
.team h3 {
  font-size: 15px;
  color: var(--brand);
  border-inline-start: 3px solid var(--brand);
  padding-inline-start: 10px;
  margin-bottom: 15px;
}
.profiles {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(min(255px, 100%), 1fr));
  gap: 14px;
}
article,
.officer {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 15px;
  border: 1px solid var(--line);
  border-radius: 12px;
}
article strong {
  font-size: 17px;
}
article small {
  display: block;
  color: var(--text-secondary);
  margin-top: 7px;
  font-size: 14px;
}
img,
.avatar {
  width: 78px;
  height: 94px;
  object-fit: cover;
  border-radius: 9px;
  background: var(--brand-soft);
  font-size: 25px;
}
.portrait {
  display: grid;
  justify-items: center;
  gap: 6px;
}
.upload {
  position: relative;
  cursor: pointer;
  overflow: hidden;
  color: var(--brand);
}
.upload:focus-within {
  outline: 2px solid var(--brand);
}
.upload input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}
.info {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(145px, 100%), 1fr));
  gap: 10px;
  flex: 1;
  min-width: 0;
  align-items: end;
}
@media (max-width: 500px) {
  .officer {
    flex-direction: column;
    align-items: stretch;
  }
  .flag {
    display: none;
  }
}
</style>
