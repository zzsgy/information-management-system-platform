<script setup lang="ts">
import { computed, reactive, ref, nextTick } from "vue";
import { can, dateTime } from "./api";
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
/** 正文按插图位置分段，图片不写入文本。修订时只传旧页号或新图，禁止加载外部网址。 */
interface Paragraph {
  text: string;
  page?: number;
  data?: string;
  src?: string;
}
const paragraphs = ref<Paragraph[]>([]);
const stamp = ref<File>(),
  removeStamp = ref(false),
  reading = ref(false),
  issue = ref("");
const editor = ref<HTMLElement>();
let cursor = 0;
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
/** 从焦点位置插入图片，按原文顺序保留已有插图。 */
async function insert(file: File, index: number) {
  if (reading.value) return;
  const previous = paragraphs.value;
  const box = editor.value?.querySelectorAll("textarea")[index];
  const part = previous[index];
  if (!part || !box) return;
  issue.value = "";
  const start = box.selectionStart,
    end = box.selectionEnd;
  reading.value = true;
  try {
    if (previous.length > 6) throw new Error("每篇最多插入 6 张图片");
    if (!["image/png", "image/jpeg"].includes(file.type))
      throw new Error("请选择 PNG 或 JPG 图片");
    const data = await partyFile(file, 2);
    if (previous !== paragraphs.value || !editor.value) return;
    const tail = part.text.slice(end);
    part.text = part.text.slice(0, start);
    previous.splice(index + 1, 0, {
      text: tail,
      page: part.page,
      data: part.data,
      src: part.src,
    });
    part.data = data;
    part.src = "data:" + file.type + ";base64," + data;
    part.page = undefined;
    await nextTick();
    const next = editor.value.querySelectorAll("textarea")[index + 1];
    next?.focus();
    next?.setSelectionRange(0, 0);
  } catch (e) {
    issue.value = (e as Error).message;
  } finally {
    reading.value = false;
  }
}
function paste(e: ClipboardEvent, index: number) {
  const file = Array.from(e.clipboardData?.files ?? []).find((f) =>
    f.type.startsWith("image/"),
  );
  if (file) {
    e.preventDefault();
    void insert(file, index);
  }
}
function choose(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  if (input.files?.[0]) void insert(input.files[0], cursor);
  input.value = "";
}
function remove(index: number) {
  const list = paragraphs.value;
  list.splice(index, 2, {
    ...list[index + 1],
    text: list[index]!.text + list[index + 1]!.text,
  });
  cursor = index;
}
async function documentData(file?: File) {
  return file
    ? partyFile(file, file.name.toLowerCase().endsWith(".pdf") ? 8 : 2)
    : undefined;
}
/** 发布和撤回前展示原文。编辑复制到独立草稿，取消时不会改变原列表。 */
function open(action: keyof typeof titles, row?: Brief) {
  mode.value = action;
  target.value = row;
  id = row?.id ?? crypto.randomUUID();
  draft.kind = row?.kind ?? "BRIEF";
  upload.value = undefined;
  removeFile.value = false;
  draft.title = row?.title ?? "";
  draft.content = row?.content ?? "";
  stamp.value = undefined;
  removeStamp.value = false;
  issue.value = "";
  cursor = 0;
  let from = 0;
  paragraphs.value = (row?.offsets ?? []).map((end, i) => {
    const part = {
      text: draft.content.slice(from, end),
      page: i + 1,
      src: media("inline", i + 1),
    };
    from = end;
    return part;
  });
  paragraphs.value.push({ text: draft.content.slice(from) });
}
async function save() {
  const path = "/office/briefs/" + id;
  if (mode.value !== "edit")
    return saveOffice(path + "/" + mode.value, {
      version: target.value?.version,
    });
  if (reading.value) throw new Error("图片读取中，请稍候");
  const file = upload.value
    ? await documentData(upload.value)
    : removeFile.value
      ? null
      : undefined;
  const seal = stamp.value
    ? await documentData(stamp.value)
    : removeStamp.value
      ? null
      : undefined;
  const images = [];
  let content = "";
  for (const part of paragraphs.value) {
    content += part.text;
    if (part.src)
      images.push({ offset: content.length, page: part.page, data: part.data });
  }
  if (content.length > 20000) throw new Error("正文最多 20000 字");
  if (
    !content.trim() &&
    !images.length &&
    !seal &&
    !(target.value?.stamps && !removeStamp.value)
  )
    throw new Error("请填写正文、插入图片或上传盖章文件");
  return saveOffice(path, {
    ...draft,
    content,
    images,
    stamp: seal,
    file,
    version: target.value?.version,
  });
}
function saved() {
  if (!target.value) list.value?.reset();
  else void list.value?.refresh();
  mode.value = undefined;
}
</script>

<template>
  <!-- @vue-generic {Brief} -->
  <OfficeList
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
    :title="mode === 'edit' ? (target ? '编辑文件' : '新增文件') : titles[mode]"
    :action="titles[mode]"
    :save="mode === 'view' ? undefined : save"
    @close="mode = undefined"
    @saved="saved"
  >
    <template v-if="mode === 'edit'">
      <label
        >文件类别<select v-model="draft.kind">
          <option v-for="(name, key) in kinds" :key="key" :value="key">
            {{ name }}
          </option>
        </select></label
      >
      <label
        >文件标题<input v-model.trim="draft.title" maxlength="120" required
      /></label>
      <div class="body-tools">
        <strong>正文</strong>
        <label class="add-image secondary"
          ><Icon name="plus" :size="15" />插入图片<input
            type="file"
            accept="image/png,image/jpeg"
            :disabled="reading"
            @change="choose"
        /></label>
      </div>
      <div ref="editor" class="picture-editor">
        <div v-for="(part, i) in paragraphs" :key="i">
          <textarea
            :aria-label="i ? '续写段落 ' + i : '正文'"
            v-model="part.text"
            :rows="paragraphs.length === 1 ? 7 : 3"
            maxlength="20000"
            :readonly="reading"
            @focus="cursor = i"
            @paste="paste($event, i)"
            placeholder="输入正文或粘贴图片，也可直接上传盖章文件"
          />
          <div v-if="part.src" class="inserted">
            <img :src="part.src" :alt="'插图 ' + (i + 1)" /><button
              class="secondary"
              type="button"
              :disabled="reading"
              @click="remove(i)"
            >
              移除插图
            </button>
          </div>
        </div>
      </div>
      <small>支持粘贴或插入 6 张 JPG、PNG 图片，每张不超过 2 MB。</small>
      <p role="alert" v-if="issue" class="form-error">{{ issue }}</p>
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
      <label
        >附件（可选）<input
          type="file"
          accept=".pdf,.jpg,.jpeg,.png"
          @change="upload = ($event.target as HTMLInputElement).files?.[0]"
        />
        <small
          >PDF 最多 20 页、8 MB，PNG 或 JPEG 不超过 2
          MB。上传后按页阅读。</small
        ></label
      >
      <label v-if="target?.pages && !upload" class="checkbox-label"
        ><input type="checkbox" v-model="removeFile" />移除原附件（{{
          target.pages
        }}
        页）</label
      >
    </template>
    <template v-else>
      <p v-if="mode === 'publish'" class="office-note">
        确认发布后，具有党务公开权限的人员可以阅读。
      </p>
      <p v-if="mode === 'withdraw'" class="office-note">
        撤回后仅管理人员可见，仍可修改并重新发布。
      </p>
      <h3>{{ draft.title }}</h3>
      <div class="reading-body">
        <template v-for="(part, i) in paragraphs" :key="i"
          ><p v-if="part.text" class="office-text">{{ part.text }}</p>
          <img v-if="part.src" :src="part.src" :alt="'正文插图 ' + (i + 1)"
        /></template>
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
.body-tools,
.inserted {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.body-tools .add-image {
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 5px;
  cursor: pointer;
}
.add-image input {
  position: absolute;
  inset: 0;
  opacity: 0;
  cursor: pointer;
}
.picture-editor {
  border: 1px solid var(--line);
  border-radius: 10px;
  overflow: hidden;
  background: var(--surface);
}
.picture-editor:focus-within {
  border-color: var(--brand);
}
.picture-editor textarea {
  width: 100%;
  resize: vertical;
  border: 0;
  display: block;
  box-shadow: none;
}
.inserted {
  padding: 10px 14px;
  background: var(--surface-muted);
}
.inserted img {
  max-width: 65%;
  max-height: 200px;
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
