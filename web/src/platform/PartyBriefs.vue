<script setup lang="ts">
import {
  computed,
  reactive,
  ref,
  watch,
  onMounted,
  onBeforeUnmount,
  inject,
} from "vue";
import PartyText from "./PartyText.vue";
import { api, can, dateTime } from "./api";
import { partyFile, saveOffice, type OfficeListRef } from "./office";
import OfficeList from "./OfficeList.vue";
import OfficeDialog from "./OfficeDialog.vue";
import Icon from "../preview/PlatformIcon.vue";

/** 草稿和已撤回简报仅由本项管理人员维护。 */
const states = { DRAFT: "草稿", PUBLISHED: "已发布", WITHDRAWN: "已撤回" };
const kinds = {
  SUPERIOR: "上级发文",
  BRANCH: "支部发文",
  NOTICE: "公示文件",
  BRIEF: "简报",
};
interface Brief {
  kind: keyof typeof kinds;
  pages: number;
  stamps: number;
  offsets: number[];
  formats?: { from: number; to: number; styles: Record<string, unknown> }[];
  id: string;
  title: string;
  content: string;
  editor: string;
  state: keyof typeof states;
  updatedAt: string;
  version: number;
}
const manager = computed(() => can("PLATFORM.PARTY_BRIEF_MANAGE"));
const list = ref<OfficeListRef>(),
  target = ref<Brief>();
const titles = {
  edit: "保存草稿",
  publish: "发布文件",
  withdraw: "撤回文件",
  view: "阅读文件",
};
const mode = ref<keyof typeof titles>(),
  draft = reactive({ title: "", content: "", kind: "BRIEF" as Brief["kind"] });
const upload = ref<File>(),
  removeFile = ref(false);
let id = "";
/** 正文编辑器使用独立的站内地址，列表和阅读页不创建可编辑区域。 */
const props = defineProps<{ route: string }>();
const page = computed(() =>
  manager.value
    ? new URLSearchParams(props.route.split("?")[1]).get("edit")
    : null,
);
const body = ref<InstanceType<typeof PartyText>>();
const stamp = ref<File>(),
  removeStamp = ref(false),
  busy = ref(false),
  issue = ref(""),
  dirty = ref(false);
const inform = inject<(message: string) => void>("inform")!;
function media(slot: string, page: number) {
  return (
    "/api/v1/office/briefs/" +
    id +
    "/pages/" +
    page +
    "?slot=" +
    slot +
    "&v=" +
    target.value?.version
  );
}
function inline(page: number) {
  return media("inline", page);
}
function leave() {
  if (
    !busy.value &&
    (!dirty.value || window.confirm("尚未保存，确定放弃本次编辑吗？"))
  ) {
    dirty.value = false;
    location.replace("#/party-briefs");
  }
}
function beforeUnload(e: BeforeUnloadEvent) {
  if (page.value && dirty.value) {
    e.preventDefault();
    e.returnValue = "";
  }
}
onMounted(() => window.addEventListener("beforeunload", beforeUnload));
onBeforeUnmount(() => window.removeEventListener("beforeunload", beforeUnload));
/** 草稿各自持有资源编号。发布与撤回沿用旧确认流程。 */
function prepare(row?: Brief) {
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  draft.kind = row?.kind ?? "BRIEF";
  draft.title = row?.title ?? "";
  draft.content = row?.content ?? "";
  stamp.value = upload.value = undefined;
  removeStamp.value = removeFile.value = dirty.value = false;
  issue.value = "";
}
// 编辑、发布预览与阅读均重新核对状态，避免使用列表中过期的草稿或权限。
let revision = 0;
async function open(action: keyof typeof titles, row?: Brief) {
  if (action === "edit") {
    location.hash = "/party-briefs?edit=" + (row?.id ?? "new");
    return;
  }
  if (!row) return;
  const ticket = ++revision;
  try {
    const detail = await api<Brief>("/office/briefs/" + row.id);
    if (ticket !== revision) return;
    if (action !== "view" && detail.version !== row.version)
      throw Error("文件已变化，请刷新列表后重试");
    prepare(detail);
    mode.value = action;
  } catch (e) {
    if (ticket === revision) inform((e as Error).message);
  }
}
watch(
  page,
  async (key) => {
    const ticket = ++revision;
    mode.value = undefined;
    prepare();
    if (!key || key === "new") return;
    try {
      if (!/^[a-f0-9-]{36}$/i.test(key)) throw Error("文件地址无效");
      const detail = await api<Brief>("/office/briefs/" + key);
      if (ticket !== revision) return;
      if (detail.state === "PUBLISHED")
        throw Error("请先撤回已发布的文件再编辑");
      prepare(detail);
    } catch (e) {
      if (ticket === revision) issue.value = (e as Error).message;
    }
  },
  { immediate: true },
);
async function documentData(file?: File) {
  return file
    ? partyFile(file, file.name.toLowerCase().endsWith(".pdf") ? 8 : 2)
    : undefined;
}
async function save() {
  return saveOffice("/office/briefs/" + id + "/" + mode.value, {
    version: target.value?.version,
  });
}
/** 保留原文件，只有显式勾选移除才传空值。保存失败留在编辑页，便于继续修改。 */
async function submit() {
  if (!body.value || busy.value) return;
  issue.value = "";
  const ticket = revision;
  busy.value = true;
  try {
    const { content, images, formats } = body.value.read();
    if (content.length > 20000) throw Error("正文最多 20000 字");
    if (
      !content.trim() &&
      !images.length &&
      !stamp.value &&
      !(target.value?.stamps && !removeStamp.value)
    )
      throw Error("请填写正文、插入图片或上传盖章文件");
    const output = {
      ...draft,
      content,
      images,
      formats:
        formats.length || target.value?.formats?.length ? formats : undefined,
      version: target.value?.version,
      file: upload.value
        ? await documentData(upload.value)
        : removeFile.value
          ? null
          : undefined,
      stamp: stamp.value
        ? await documentData(stamp.value)
        : removeStamp.value
          ? null
          : undefined,
    };
    if (ticket !== revision) return;
    await saveOffice("/office/briefs/" + id, output);
    if (ticket !== revision) return;
    inform("草稿已保存，可在列表中确认发布。");
    dirty.value = false;
    if (page.value) location.replace("#/party-briefs");
  } catch (e) {
    if (ticket === revision) issue.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function saved() {
  if (!target.value) list.value?.reset();
  else void list.value?.refresh();
  mode.value = undefined;
}
</script>

<template>
  <form
    v-if="page"
    class="office-page brief-editor"
    @submit.prevent="submit"
    @input="dirty = true"
  >
    <header class="page-heading">
      <div>
        <div class="eyebrow">党建工作　/　党务公开</div>
        <h1>{{ page === "new" ? "新增文件" : "编辑文件" }}</h1>
      </div>
      <div class="office-actions">
        <button type="button" class="secondary" :disabled="busy" @click="leave">
          返回列表
        </button>
        <button
          v-if="page === 'new' || target?.id === page"
          class="primary"
          :disabled="busy"
        >
          {{ busy ? "保存中…" : "保存草稿" }}
        </button>
      </div>
    </header>
    <p role="alert" v-if="issue" class="form-error">{{ issue }}</p>
    <fieldset
      v-if="page === 'new' || target?.id === page"
      :disabled="busy"
      class="panel paper"
      :inert="busy"
    >
      <div class="brief-fields">
        <label
          >文件类别<select v-model="draft.kind">
            <option v-for="(name, key) in kinds" :key="key" :value="key">
              {{ name }}
            </option>
          </select></label
        >
        <label
          >文件标题<input
            v-model.trim="draft.title"
            placeholder="请输入文件标题"
            maxlength="120"
            required
        /></label>
      </div>
      <strong>正文</strong>
      <PartyText
        ref="body"
        :key="page"
        :content="draft.content"
        :offsets="target?.offsets ?? []"
        :media="inline"
        :formats="target?.formats"
        @change="dirty = true"
      />
      <div class="brief-files">
        <div>
          <label
            >盖章文件（直接展示）<input
              type="file"
              accept=".pdf,.jpg,.jpeg,.png"
              @change="stamp = ($event.target as HTMLInputElement).files?.[0]"
          /></label>
          <label v-if="target?.stamps && !stamp" class="checkbox-label"
            ><input type="checkbox" v-model="removeStamp" />移除原盖章文件（{{
              target.stamps
            }}
            页）</label
          >
        </div>
        <div>
          <label
            >附件（可选）<input
              type="file"
              accept=".pdf,.jpg,.jpeg,.png"
              @change="upload = ($event.target as HTMLInputElement).files?.[0]"
          /></label>
          <label v-if="target?.pages && !upload" class="checkbox-label"
            ><input type="checkbox" v-model="removeFile" />移除原附件（{{
              target.pages
            }}
            页）</label
          >
        </div>
      </div>
      <small
        >盖章文件和附件分别支持 PDF（最多 20 页、8 MB）或 JPG、PNG（最大 2
        MB）。保存草稿后可在列表中预览并发布。</small
      >
    </fieldset>
  </form>
  <!-- @vue-generic {Brief} -->
  <OfficeList
    v-else
    ref="list"
    section="党建工作"
    heading="党务公开"
    icon="file"
    :categories="kinds"
    :filters="manager ? states : undefined"
    path="/office/briefs"
    :description="
      manager
        ? '管理发文、公示和简报。已发布的内容需先撤回再修订。'
        : '查阅上级和支部发文、公示文件及简报。'
    "
    placeholder="搜索标题或正文"
    empty="暂无党务公开内容"
  >
    <template #actions
      ><button v-if="manager" class="primary" @click="open('edit')">
        <Icon name="plus" :size="16" />新增文件
      </button></template
    >
    <template #default="{ row }">
      <div class="office-main">
        <div class="office-heading">
          <span class="office-tag">{{ kinds[row.kind] }}</span
          ><strong>{{ row.title }}</strong
          ><span v-if="row.stamps" class="office-tag"
            >盖章件 · {{ row.stamps }} 页</span
          ><span v-if="row.pages" class="office-tag quiet">含附件</span
          ><span
            v-if="manager"
            class="office-tag"
            :class="{ quiet: row.state !== 'PUBLISHED' }"
            >{{ states[row.state] }}</span
          >
        </div>
        <span class="office-meta"
          >{{ row.editor }}　{{ dateTime(row.updatedAt) }}</span
        >
        <span class="brief-excerpt">{{ row.content }}</span>
      </div>
      <div class="office-actions">
        <button class="secondary" @click="open('view', row)">阅读全文</button>
        <template v-if="manager">
          <button
            v-if="row.state === 'PUBLISHED'"
            class="text-button"
            @click="open('withdraw', row)"
          >
            撤回
          </button>
          <template v-else
            ><button class="secondary" @click="open('edit', row)">编辑</button>
            <button class="primary" @click="open('publish', row)">
              发布
            </button></template
          >
        </template>
      </div>
    </template>
  </OfficeList>
  <OfficeDialog
    v-if="mode"
    :title="titles[mode]"
    :action="titles[mode]"
    :save="mode === 'view' ? undefined : save"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="target">
      <p v-if="mode === 'publish'" class="office-note">
        确认发布后，具有党务公开权限的人员可以阅读。
      </p>
      <p v-if="mode === 'withdraw'" class="office-note">
        撤回后仅管理人员可见，仍可修改并重新发布。
      </p>
      <h3>{{ draft.title }}</h3>
      <div class="reading-body">
        <PartyText
          v-if="draft.content || target.offsets.length"
          readonly
          :content="draft.content"
          :offsets="target.offsets"
          :formats="target.formats"
          :media="inline"
        />
        <a
          v-for="page in target?.stamps ?? 0"
          :key="'seal' + page"
          :href="media('stamp', page)"
          target="_blank"
          rel="noopener"
          ><img
            :src="media('stamp', page)"
            loading="lazy"
            :alt="'盖章文件第 ' + page + ' 页'"
        /></a>
      </div>
      <template v-if="target?.pages"
        ><h3>附件</h3>
        <a
          v-for="page in target.pages"
          :key="page"
          :href="'/api/v1/office/briefs/' + target.id + '/pages/' + page"
          target="_blank"
          rel="noopener"
        >
          <img
            :src="'/api/v1/office/briefs/' + target.id + '/pages/' + page"
            loading="lazy"
            :alt="'查看附件第 ' + page + ' 页原图'"
            style="width: 100%; border: 1px solid var(--line)"
          />
        </a>
      </template>
    </template>
  </OfficeDialog>
</template>
<style scoped>
.paper {
  display: grid;
  gap: 12px;
  padding: clamp(16px, 2vw, 32px);
  margin: 0;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.brief-editor {
  max-width: 1260px;
}
.brief-fields,
.brief-files {
  display: grid;
  grid-template-columns: minmax(160px, 1fr) minmax(0, 4fr);
  gap: 20px;
  margin-bottom: 10px;
}
.brief-files {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin: 8px 0 0;
}
.brief-files > div {
  display: grid;
  gap: 10px;
  align-content: start;
  background: var(--surface-muted);
  border-radius: 10px;
  padding: 16px;
  min-width: 0;
}
.paper label:not(.checkbox-label) {
  display: grid;
  gap: 9px;
  min-width: 0;
  font-weight: 600;
}
.paper label :is(input:not([type="checkbox"]), select) {
  min-width: 0;
  width: 100%;
  background: var(--surface);
  font-weight: 400;
}
.paper small {
  color: var(--text-secondary);
  line-height: 1.7;
}
.brief-editor .form-error {
  margin: 12px 0;
}
@media (max-width: 680px) {
  .brief-fields,
  .brief-files {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
  }
}
.reading-body {
  display: grid;
  gap: 12px;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
.reading-body img {
  display: block;
  max-width: 100%;
  margin: auto;
}
.reading-body a img {
  width: 100%;
  border: 1px solid var(--line);
}

.brief-excerpt {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  line-height: 1.7;
  overflow: hidden;
}
</style>
