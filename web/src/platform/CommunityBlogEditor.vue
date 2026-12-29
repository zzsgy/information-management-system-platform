<script setup lang="ts">
import { ref, watch } from "vue";
import DocumentEditor from "./AnnouncementEditor.vue";
import { api } from "./api";
import { CommunityBlogBody } from "./blogMarkdown";
import { markdownImageKeys, type MarkdownImageDraft } from "./markdownImages";
import { favoriteImageSource } from "./communityFavorites";
import CommunityEmojiPicker from "./CommunityEmojiPicker.vue";

/** 跨设备草稿用同一标识和版本保存，失败时保留编辑器中的内容。 */
const props = defineProps<{
  id: string;
  existing: boolean;
  importMode?: boolean;
  topics?: string[];
}>();
const emit = defineEmits<{ done: []; cancel: []; draftSaved: [id: string] }>();
const topic = ref("综合技术");
const title = ref(""),
  body = ref(""),
  version = ref(0),
  error = ref(""),
  notice = ref(""),
  busy = ref(false),
  ready = ref(false);
/** 浏览器中的新图随草稿一次提交；已保存的图片按文章权限读取。 */
const images = ref<MarkdownImageDraft[]>([]),
  preparing = ref(false),
  picking = ref(false);
const editor = ref<InstanceType<typeof DocumentEditor>>();
const trigger = ref<HTMLButtonElement>();
const imageKeys = ref<string[]>([]),
  imported = ref(false),
  loadingFavorite = ref(false);
const draftBase = () =>
  "/api/v1/technical-library/articles/" + props.id + "/draft/images";

interface Draft {
  title: string;
  topic: string;
  body: string;
  version: number;
  imageKeys: string[];
}
watch(
  () => props.id,
  async (id, _, cleanup) => {
    let active = true;
    cleanup(() => {
      active = false;
    });
    ready.value = false;
    images.value = [];
    picking.value = false;
    imageKeys.value = [];
    imported.value = false;
    error.value = "";
    notice.value = "";
    if (!props.existing) {
      topic.value = "综合技术";
      title.value = "";
      body.value = "";
      version.value = 0;
      ready.value = true;
      return;
    }
    try {
      const item = await api<Draft>(
        "/technical-library/articles/" + id + "/draft",
      );
      if (active) {
        title.value = item.title;
        topic.value = item.topic;
        body.value = item.body;
        imageKeys.value = item.imageKeys;
        version.value = item.version;
        ready.value = true;
      }
    } catch (e) {
      if (active) error.value = (e as Error).message;
    }
  },
  { immediate: true },
);
/** 文件和图片全部解析成功后才填入新草稿，失败可重新选择。 */
const folderFiles = ref<File[]>([]),
  documentChoices = ref<File[]>([]);
async function readFiles(event: Event) {
  const input = event.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = "";
  if (!files.length) return;
  const { articleFiles } = await import("./technicalArticleImport");
  folderFiles.value = files;
  documentChoices.value = articleFiles(files);
  error.value = "";
  if (!documentChoices.value.length) {
    error.value = "请选择一份 Markdown、Word、Excel 或 PDF 文档。";
    return;
  }
  if (documentChoices.value.length === 1)
    await importChoice(documentChoices.value[0]!);
}
function chooseDocument(event: Event) {
  const select = event.target as HTMLSelectElement;
  const file = documentChoices.value[select.selectedIndex - 1];
  select.value = "";
  if (file) void importChoice(file);
}
async function importChoice(file: File) {
  preparing.value = true;
  error.value = "";
  try {
    const { importTechnicalArticle } = await import("./technicalArticleImport");
    const content = await importTechnicalArticle(file, folderFiles.value);
    folderFiles.value = [];
    documentChoices.value = [];
    body.value = content.body;
    title.value = content.title;
    images.value = content.images;
    imageKeys.value = content.images.map((i) => i.id);
    imported.value = true;
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    preparing.value = false;
  }
}
/** 收藏图片复用本人原接口，按普通插图提交，读者无需访问作者收藏。 */
async function favorite(id: string) {
  if (busy.value || preparing.value || loadingFavorite.value) return;
  error.value = "";
  loadingFavorite.value = true;
  try {
    const response = await fetch(favoriteImageSource(id), {
      credentials: "same-origin",
      cache: "no-store",
    });
    if (!response.ok) throw Error("未能读取收藏图片，请重新选择。");
    const blob = await response.blob();
    await editor.value?.insertImage(
      new File([blob], "收藏表情", { type: blob.type }),
    );
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    loadingFavorite.value = false;
  }
}

/** 原导入文稿未经修改时原样保存，富文本与工具栏预览取同一份快照。 */
async function save(publish: boolean) {
  if (
    busy.value ||
    preparing.value ||
    loadingFavorite.value ||
    !ready.value ||
    !editor.value
  )
    return;
  error.value = "";
  notice.value = "";
  try {
    const draft = editor.value.read();
    if (!title.value.trim() || (publish && !draft.body.trim()))
      throw Error("请填写标题，提交审核时还需填写正文。");
    if (publish && markdownImageKeys(draft.body, false, true).has(undefined))
      throw Error(
        "正文有未导入的配图。请使用「插入图片」替换外部地址，或从本地同时导入文章和配图。",
      );
    busy.value = true;
    const item = await api<Draft>(
      "/technical-library/articles/" + props.id + "/draft",
      {
        method: "PUT",
        body: JSON.stringify({
          title: title.value,
          topic: topic.value.trim() || "综合技术",
          body: draft.body,
          version: version.value,
          publish,
          imageKeys: draft.keys,
          images: draft.images.map((item) => ({
            id: item.id,
            data: item.dataUrl.split(",")[1],
          })),
        }),
      },
    );
    // 保存后以服务端返回的草稿和图片编号作为下一次编辑的基线，避免二次提交重复上传。
    body.value = item.body;
    version.value = item.version;
    imageKeys.value = item.imageKeys;
    images.value = [];
    picking.value = false;
    imported.value = false;
    if (publish) emit("done");
    else {
      emit("draftSaved", props.id);
      notice.value = "草稿已保存到你的账号。";
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <form class="forum-card hub-editor" @submit.prevent="save(true)">
    <h2>
      {{
        existing || version
          ? "修订文章"
          : importMode
            ? "导入技术文章"
            : "写技术文章"
      }}
    </h2>
    <div v-if="importMode && !body && !version" class="article-file-picker">
      <label
        >选择文档和配图<input
          type="file"
          multiple
          :disabled="preparing"
          accept=".md,.markdown,.docx,.xls,.xlsx,.pdf,image/*"
          @change="readFiles"
      /></label>
      <label
        >选择含配图的文章文件夹<input
          type="file"
          webkitdirectory
          multiple
          :disabled="preparing"
          @change="readFiles"
      /></label>
      <label v-if="documentChoices.length > 1"
        >选择要导入的文章
        <select :disabled="preparing" @change="chooseDocument">
          <option value="">请选择文档</option>
          <option v-for="(file, i) in documentChoices" :key="i" :value="i">
            {{ file.webkitRelativePath || file.name }}
          </option>
        </select>
      </label>
      <small
        >支持 Markdown、Word（.docx）、Excel 和 PDF，每份最大 16 MB。Markdown
        引用本地图片时，请同时选择配图或文章文件夹。</small
      >
    </div>
    <p v-if="preparing" role="status">正在处理文件和配图…</p>
    <fieldset :disabled="busy || preparing || loadingFavorite || !ready">
      <label
        >文章标题<input
          v-model="title"
          maxlength="120"
          placeholder="给教程、论文解读或实践笔记起个标题"
      /></label>
      <label
        >专题<input
          v-model="topic"
          list="technical-topics"
          maxlength="60"
          placeholder="选择或输入专题名称"
      /></label>
      <datalist id="technical-topics">
        <option v-for="item in topics" :key="item" :value="item" />
      </datalist>
      <DocumentEditor
        v-if="ready"
        ref="editor"
        :key="version + '-' + imported"
        article
        :value="body"
        :image-keys="imageKeys"
        :image-base="draftBase()"
        :imported="images"
        :start-preview="imported"
        :disabled="busy"
        v-model:preparing="preparing"
      >
        <template #extras>
          <button
            ref="trigger"
            type="button"
            class="forum-tool"
            :aria-expanded="picking"
            @mousedown.prevent
            @click="picking = !picking"
          >
            😊 表情
          </button>
        </template>
        <template #accessory>
          <CommunityEmojiPicker
            v-if="picking"
            :trigger="trigger"
            @close="picking = false"
            @symbol="(value) => editor?.insertSymbol(value)"
            @image="favorite"
          />
        </template>
        <template #article-preview="{ snapshot }">
          <CommunityBlogBody
            :value="snapshot.body"
            :images="snapshot.images"
            :image-base="draftBase()"
          />
        </template>
      </DocumentEditor>
      <small
        >以本人姓名发表。提交后经社区管理员审核公开；已发布文章重新送审期间会暂时退出公开列表。</small
      >
      <div class="hub-actions">
        <button type="button" class="secondary" @click="save(false)">
          保存草稿</button
        ><button class="primary">提交审核</button>
      </div>
    </fieldset>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <button
      type="button"
      class="forum-text"
      :disabled="busy"
      @click="emit('cancel')"
    >
      返回文章列表
    </button>
  </form>
</template>
